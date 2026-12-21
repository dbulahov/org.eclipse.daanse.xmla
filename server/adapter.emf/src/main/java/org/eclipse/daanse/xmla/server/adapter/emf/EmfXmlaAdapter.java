/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.xmla.server.adapter.emf;

import java.io.InputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import javax.xml.namespace.QName;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

import org.eclipse.daanse.xmla.model.ext.Authenticate;
import org.eclipse.daanse.xmla.model.ext.AuthenticateResponse;
import org.eclipse.daanse.xmla.model.ext.ExtFactory;
import org.eclipse.daanse.xmla.model.ext.ExtPackage;
import org.eclipse.daanse.xmla.model.io.DiscoverRequestReader;
import org.eclipse.daanse.xmla.model.io.EcoreXmlReader;
import org.eclipse.daanse.xmla.model.io.EcoreXmlWriter;
import org.eclipse.daanse.xmla.model.io.ExecuteRequestReader;
import org.eclipse.daanse.xmla.model.io.RestrictionsGuard;
import org.eclipse.daanse.xmla.model.io.RowsetCatalog;
import org.eclipse.daanse.xmla.model.io.RowsetSchemaWriter;
import org.eclipse.daanse.xmla.model.io.SoapEnvelopeReader;
import org.eclipse.daanse.xmla.model.io.SoapEnvelopeWriter;
import org.eclipse.daanse.xmla.model.io.SoapFaultWriter;
import org.eclipse.daanse.xmla.model.io.UnknownCommandException;
import org.eclipse.daanse.xmla.model.io.UnknownRequestTypeException;
import org.eclipse.daanse.xmla.model.io.XmlaMessageCodec;
import org.eclipse.daanse.xmla.model.io.XmlaNamespaces;
import org.eclipse.daanse.xmla.model.io.XmlaParseException;
import org.eclipse.daanse.xmla.model.soap.BeginSessionHeader;
import org.eclipse.daanse.xmla.model.soap.EndSessionHeader;
import org.eclipse.daanse.xmla.model.soap.ProtocolCapabilitiesHeader;
import org.eclipse.daanse.xmla.model.soap.SessionHeader;
import org.eclipse.daanse.xmla.model.soap.SoapFactory;
import org.eclipse.daanse.xmla.model.soap.UnknownHeader;
import org.eclipse.daanse.xmla.model.xmla.Discover;
import org.eclipse.daanse.xmla.model.xmla.Execute;
import org.eclipse.daanse.xmla.model.xmla.Properties;
import org.eclipse.daanse.xmla.model.xmla.PropertyList;
import org.eclipse.daanse.xmla.model.xmla.RestrictionEntry;
import org.eclipse.daanse.xmla.model.xmla.Statement;
import org.eclipse.daanse.xmla.api.AuthenticationRequiredException;
import org.eclipse.daanse.xmla.api.RowStream;
import org.eclipse.daanse.xmla.api.XmlaCommandFailedException;
import org.eclipse.daanse.xmla.api.XmlaConnector;
import org.eclipse.daanse.xmla.api.XmlaRefusedException;
import org.eclipse.daanse.xmla.api.XmlaRequest;
import org.eclipse.daanse.xmla.api.XmlaSessionHandler;
import org.eclipse.daanse.xmla.api.XmlaSessionRequest;
import org.eclipse.daanse.xmla.api.auth.AuthenticatedIdentity;
import org.eclipse.daanse.xmla.api.auth.InbandAuthenticator;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.util.ExtendedMetaData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Serves an XMLA request from a byte stream, with the model doing the
 * describing.
 * <p>
 * Nothing is buffered on either side: the request is streamed from the first
 * body element, the response written as the rows are produced. The request
 * reaches the {@link XmlaConnector} as a {@link Discover} or an {@link Execute}
 * and the EObjects it answers with go on the wire.
 * <p>
 * A request type with no model is not guessed - {@link RowsetCatalog} decides.
 * {@link AuthenticationRequiredException} is not a SOAP fault: it propagates to
 * the transport, which turns it into the {@code 401} challenge. Anything else
 * thrown before the first byte becomes a fault; after it, the response is partly
 * written, so the failure is logged and the stream abandoned.
 */
public class EmfXmlaAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(EmfXmlaAdapter.class);

    private static final XMLOutputFactory OUTPUT = XMLOutputFactory.newInstance();

    /** The ext namespace, where Authenticate lives. */
    private static final String EXT = "http://schemas.microsoft.com/analysisservices/2003/ext";

    /**
     * {@code XMLAnalysisError.0xC10E0002}: the authentication method is not
     * supported - no {@link InbandAuthenticator} is registered, or the handshake
     * failed.
     */
    private static final Long ERROR_AUTHENTICATION_UNSUPPORTED = 3238920194L;
    private static final String ERROR_SOURCE = "Daanse XMLA";

    /**
     * What {@code ProtocolCapabilities} may negotiate: nothing. Binary XML and
     * compression are what the header exists for, and echoing one would have the
     * client switch to an encoding this server cannot read.
     */
    private static final List<String> SUPPORTED_CAPABILITIES = List.of();

    private final XmlaConnector connector;
    private final XmlaSessionHandler sessions;
    private final InbandAuthenticator inband;
    private final AccessPolicy policy;

    /**
     * @param sessions {@code null} for a stateless endpoint: no session is ever
     *                 opened and no session header echoed, which the specification
     *                 allows
     * @param inband   {@code null} when no in-band security package is available:
     *                 an {@code Authenticate} is then refused with the
     *                 specification's own error
     */
    public EmfXmlaAdapter(XmlaConnector connector, XmlaSessionHandler sessions, InbandAuthenticator inband) {
        this(connector, sessions, inband, AccessPolicy.OPEN);
    }

    public EmfXmlaAdapter(XmlaConnector connector, XmlaSessionHandler sessions, InbandAuthenticator inband,
            AccessPolicy policy) {
        this.connector = connector;
        this.sessions = sessions;
        this.inband = inband;
        this.policy = policy;
    }

    /** A stateless, transport-authenticated endpoint. */
    public EmfXmlaAdapter(XmlaConnector connector) {
        this(connector, null, null);
    }

    /**
     * Reads one request and writes one response.
     *
     * @throws AuthenticationRequiredException if the connector refuses the
     *                                         anonymous request — the transport
     *                                         answers the challenge, not this class
     */
    public void handle(InputStream source, OutputStream target, XmlaRequest context) {
        Exchange exchange = new Exchange(context);
        boolean started = false;
        try {
            started = serve(source, target, exchange);
        } catch (XMLStreamException | RuntimeException e) {
            if (e instanceof AuthenticationRequiredException refused) {
                // Flies before the first byte by construction; the transport owns the 401.
                throw refused;
            }
            if (started) {
                // Part of the response is already on the wire, so a fault written now would
                // produce a document that is neither.
                LOGGER.error("failed after the response had started; abandoning it", e);
                return;
            }
            LOGGER.debug("answering with a SOAP fault", e);
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            writeFault(exchange, target, SoapFaultWriter.Kind.SERVER, message, null);
        } finally {
            exchange.keep(sessions);
            if (!started && exchange.minted != null && sessions != null) {
                // The response never went out, so the client was never told this id and could
                // never end it.
                sessions.endSession(exchange.minted, context);
            }
        }
    }

    /** What one message did that must be undone if it never reaches the client. */
    private static final class Exchange {

        private final XmlaRequest incoming;
        private String minted;
        /**
         * The session an {@code EndSession} header asks to close, held until the
         * request is allowed to be served. Ending it while reading the headers would
         * mean a request that is about to be refused had already had its effect.
         */
        private String ending;

        /** The request being served, from the moment it could be read; {@code null} before. */
        private XmlaRequest served;
        private String method;
        private String requestType;
        private Map<String, String> restrictions;
        private PropertyList properties;
        private String commandText;
        private Instant startedAt;
        private boolean failed;
        private Long errorCode;
        private String error;

        private Exchange(XmlaRequest incoming) {
            this.incoming = incoming;
        }

        /** What the request asks, as soon as it could be read. */
        private void begin(XmlaRequest request, String method, String requestType,
                Map<String, String> restrictions, Properties properties,
                String commandText) {
            this.served = request;
            this.method = method;
            this.requestType = requestType;
            this.restrictions = restrictions;
            this.properties = properties == null ? null : properties.getPropertyList();
            this.commandText = commandText;
            this.startedAt = Instant.now();
        }

        /** The request was answered with an error, with its number where it has one. */
        private void failed(Long code, String description) {
            this.failed = true;
            this.errorCode = code;
            this.error = description == null ? "" : description;
        }

        /** Keeps the request in its session, if it was read and belongs to one this server holds. */
        private void keep(XmlaSessionHandler sessions) {
            if (served == null || sessions == null || served.sessionId() == null) {
                return;
            }
            sessions.session(served.sessionId())
                    .ifPresent(session -> session.served(new XmlaSessionRequest(0, method,
                            requestType, properties == null ? null : properties.getCatalog(), restrictions,
                            answerProperties(properties),
                            properties == null ? null : properties.getDbpropMsmdRequestID(),
                            commandText, startedAt, Instant.now(), failed ? errorCode : null,
                            failed ? error : null)));
        }
    }

    /**
     * The properties a request keeps in its session: those that change what the answer holds or how it is written.
     * The rest (timeouts, client names, the request id itself, which is kept apart) say nothing about the answer.
     */
    private static final Set<String> ANSWER_PROPERTIES = Set.of("AxisFormat", "Content", "Cube",
            "DbpropMsmdOptimizeResponse", "EffectiveRoles", "EffectiveUserName", "Format", "LocaleIdentifier",
            "MaximumRows", "MdxMissingMemberMode", "Roles");

    /** The properties of {@link #ANSWER_PROPERTIES} a request set, in the order of the model. */
    private static Map<String, String> answerProperties(
            PropertyList properties) {
        Map<String, String> kept = new LinkedHashMap<>();
        if (properties == null) {
            return kept;
        }
        for (EStructuralFeature feature : properties.eClass().getEAllStructuralFeatures()) {
            String name = ExtendedMetaData.INSTANCE.getName(feature);
            if (ANSWER_PROPERTIES.contains(name) && properties.eIsSet(feature) && !feature.isMany()) {
                kept.put(name, String.valueOf(properties.eGet(feature)));
            }
        }
        return kept;
    }

    /** The restrictions of a Discover, in the order the request lists them. */
    private static Map<String, String> restrictionsOf(Discover discover) {
        Map<String, String> restrictions = new LinkedHashMap<>();
        if (discover.getRestrictions() != null) {
            for (RestrictionEntry entry : discover.getRestrictions()
                    .getRestrictionList()) {
                restrictions.put(entry.getName(), entry.getValue());
            }
        }
        return restrictions;
    }

    /**
     * @return whether the response has begun, so the caller knows a fault is still
     *         possible
     */
    private boolean serve(InputStream source, OutputStream target, Exchange exchange) throws XMLStreamException {
        SoapEnvelopeReader.Envelope envelope = SoapEnvelopeReader.read(source);

        // SOAP 1.1: a header block carrying mustUnderstand="1" that the receiver does
        // not understand must be refused and the message not processed further - so
        // this
        // decides before any session is opened, honoured or ended.
        String notUnderstood = firstNotUnderstood(envelope.headers());
        if (notUnderstood != null) {
            writeFault(exchange, target, SoapFaultWriter.Kind.MUST_UNDERSTAND, "the header " + notUnderstood
                    + " carries mustUnderstand but this " + "server does not implement it", null);
            return false;
        }

        XmlaRequest request;
        try {
            request = applySessionHeaders(envelope.headers(), exchange);
            request = restoreIdentity(request, exchange.ending);
        } catch (XmlaRefusedException refused) {
            writeRefusal(exchange, target, refused);
            return false;
        }

        QName body = envelope.bodyElement();
        if (body == null) {
            writeFault(exchange, target, SoapFaultWriter.Kind.CLIENT, "the SOAP body is empty", null);
            return false;
        }
        if (EXT.equals(body.getNamespaceURI()) && "Authenticate".equals(body.getLocalPart())) {
            return authenticate(envelope, target, request, exchange);
        }
        if (!XmlaNamespaces.XMLA.equals(body.getNamespaceURI())) {
            writeFault(exchange, target, SoapFaultWriter.Kind.CLIENT,
                    "the body element " + body + " is not an XMLA request", null);
            return false;
        }

        if ("Discover".equals(body.getLocalPart())) {
            boolean started = discover(envelope, target, request, exchange);
            endPending(exchange, request);
            return started;
        }
        if ("Execute".equals(body.getLocalPart())) {
            boolean started = execute(envelope, target, request, exchange);
            endPending(exchange, request);
            return started;
        }
        writeFault(exchange, target, SoapFaultWriter.Kind.CLIENT,
                "the body element " + body.getLocalPart() + " is neither Discover nor Execute", null);
        return false;
    }

    /**
     * The name of the first header block that demands understanding and does not
     * get it.
     *
     * @return {@code null} if every such block is understood
     */
    private static String firstNotUnderstood(List<EObject> headers) {
        for (EObject header : headers) {
            if (header instanceof UnknownHeader unknown && unknown.isMustUnderstand()) {
                return "{" + unknown.getNamespaceUri() + "}" + unknown.getLocalName();
            }
            if (header instanceof ProtocolCapabilitiesHeader capabilities) {
                for (String wanted : capabilities.getCapability()) {
                    if (!SUPPORTED_CAPABILITIES.contains(wanted) && capabilities.isMustUnderstand()) {
                        return "ProtocolCapabilities/" + wanted;
                    }
                }
            }
        }
        return null;
    }

    /**
     * @return whether the response has begun, so the caller knows a fault is still
     *         possible
     */
    private boolean discover(SoapEnvelopeReader.Envelope envelope, OutputStream target, XmlaRequest request,
            Exchange exchange) throws XMLStreamException {
        Discover discover;
        try {
            discover = DiscoverRequestReader.read(envelope.cursor());
        } catch (UnknownRequestTypeException unknown) {
            exchange.begin(request, "Discover", unknown.requestType(), Map.of(), null, null);
            writeRefusal(exchange, target, unknown.line() < 1 || unknown.column() < 1
                    ? XmlaRefusedException.unknownRequestType(unknown.requestType())
                    : XmlaRefusedException.unknownRequestType(unknown.requestType(),
                            unknown.line(), unknown.column()));
            return false;
        }

        String requestType = discover.getRequestType().getLiteral();
        exchange.begin(request, "Discover", requestType, restrictionsOf(discover), discover.getProperties(), null);
        if (!policy.allowsDiscover(requestType, !request.isAuthenticated())) {
            throw new AuthenticationRequiredException("the rowset " + requestType + " is not served anonymously");
        }
        try {
            checkContent(discover.getProperties());
            checkFormat(discover.getProperties());
        } catch (XmlaRefusedException refused) {
            writeRefusal(exchange, target, refused);
            return false;
        }
        // Every restriction validated against the model's metadata before dispatch. The
        // per-rowset tables are normative ([MS-SSAS] 3.1.4.2.2.1.1), and a required
        // restriction omitted means the request fails.
        Optional<RestrictionsGuard.Refusal> refusal = RestrictionsGuard.validate(discover);
        if (refusal.isPresent()) {
            writeFault(exchange, target, refusal.get().kind(), refusal.get().message(), refusal.get().errorCode());
            return false;
        }
        Optional<EClass> rowEClass = RowsetCatalog.forRequestType(requestType);
        if (rowEClass.isEmpty()) {
            // The enumeration and the catalogue are both built from the model, so this
            // cannot
            // happen while they agree; the alternative is writing rows against a null
            // EClass.
            writeRefusal(exchange, target,
                    XmlaRefusedException.unknownRequestType(requestType));
            return false;
        }

        List<EObject> rows;
        try {
            rows = connector.discover(discover, request);
        } catch (XmlaRefusedException refused) {
            writeRefusal(exchange, target, refused);
            return false;
        } catch (XmlaCommandFailedException failed) {
            LOGGER.debug("answering with an in-band error", failed);
            exchange.failed(failed.errorCode(), failed.getMessage());
            XmlaMessageCodec.writeDiscoverResponse(target, responseHeaders(request, envelope.headers()),
                    rowEClass.get(), Collections.emptyIterator(), messagesOf(failed));
            return true;
        }
        if (rows == null) {
            rows = List.of();
        }
        if (rows.isEmpty() && "DISCOVER_SCHEMA_ROWSETS".equals(requestType)) {
            // The one rowset a server answers about itself, and the model holds all of
            // it: request types, restrictions in order, the mask over their ordinals. A
            // connector that answers it itself is left alone; one that says what it
            // serves gets that announced, and the whole model is the fallback rather
            // than the goal - a rowset announced and then refused is a promise broken
            // on the next request.
            Set<String> served = connector.served();
            rows = served.isEmpty() ? RowsetCatalog.schemaRowsets() : RowsetCatalog.schemaRowsets(served);
        }
        if ("DISCOVER_DATASOURCES".equals(requestType)) {
            statePolicyInAuthenticationMode(rows);
        }

        XmlaMessageCodec.writeDiscoverResponse(target, responseHeaders(request, envelope.headers()), rowEClass.get(),
                rows.iterator());
        return true;
    }

    /** The values of Content, [MS-SSAS] 3.1.4.2.2.1.2.1, as Analysis Services takes them: in any case. */
    private static final Set<String> CONTENT_VALUES = Set.of("none", "schema", "data",
            "schemadata", "metadata");

    /** Refuses a Content the property does not take, before any connector sees the request. */
    static void checkContent(Properties properties) {
        if (properties == null || properties.getPropertyList() == null) {
            return;
        }
        String content = properties.getPropertyList().getContent();
        if (content != null && !CONTENT_VALUES.contains(content.toLowerCase(Locale.ROOT))) {
            throw XmlaRefusedException.invalidPropertyValue("Content", content);
        }
    }

    /**
     * The values of Format, [MS-SSAS] 3.1.4.2.2.1.2.1. Taken in any case here: Analysis Services refuses a value it
     * does not know, and nothing showed how it takes another case of a known one.
     */
    private static final Set<String> FORMAT_VALUES = Set.of("tabular", "multidimensional",
            "native");

    /** Refuses a Format the property does not take, before any connector sees the request. */
    static void checkFormat(Properties properties) {
        if (properties == null || properties.getPropertyList() == null) {
            return;
        }
        String format = properties.getPropertyList().getFormat();
        if (format != null && !FORMAT_VALUES.contains(format.toLowerCase(Locale.ROOT))) {
            throw XmlaRefusedException.invalidPropertyValue("Format", format);
        }
    }

    /** The value of AuthenticationMode when the transport demands a login. */
    private static final String AUTHENTICATED = "Authenticated";

    /**
     * Makes DISCOVER_DATASOURCES say what this endpoint demands.
     * <p>
     * [MS-SSAS] on the column: {@code Unauthenticated} means "no user ID or
     * password has to be sent", {@code Authenticated} that they "MUST be included".
     * A connector is handed a caller, not a policy, so it states the open case and
     * this layer corrects it. Since both this rowset and DISCOVER_PROPERTIES are
     * answered anonymously - a client has to ask before it knows whom to introduce
     * itself as - the column is the only thing announcing that a challenge comes.
     */
    private void statePolicyInAuthenticationMode(List<EObject> rows) {
        if (!policy.requirePrincipal()) {
            return;
        }
        for (EObject row : rows) {
            EStructuralFeature mode = row.eClass().getEStructuralFeature("authenticationMode");
            if (mode != null && !mode.isMany()) {
                row.eSet(mode, AUTHENTICATED);
            }
        }
    }

    /** @return whether the response has begun */
    private boolean execute(SoapEnvelopeReader.Envelope envelope, OutputStream target, XmlaRequest request,
            Exchange exchange) throws XMLStreamException {
        Execute execute;
        try {
            execute = ExecuteRequestReader.read(envelope.cursor());
        } catch (UnknownCommandException unknown) {
            exchange.begin(request, "Execute", null, Map.of(), null, null);
            writeFault(exchange, target, SoapFaultWriter.Kind.CLIENT, unknown.getMessage(), null);
            return false;
        } catch (XmlaParseException unparsable) {
            exchange.begin(request, "Execute", null, Map.of(), null, null);
            // a command that will not parse, in the number and words Analysis Services refuses it with
            writeFault(exchange, target, SoapFaultWriter.Kind.CLIENT, unparsable.getMessage(), unparsable.errorCode());
            return false;
        }

        EObject command = execute.getCommand();
        exchange.begin(request, "Execute", command == null ? null : command.eClass().getName(), Map.of(),
                execute.getProperties(),
                command instanceof Statement statement ? statement.getStatement()
                        : null);
        if (!policy.allowsExecute(!request.isAuthenticated())) {
            throw new AuthenticationRequiredException("commands are not run anonymously");
        }
        try {
            checkContent(execute.getProperties());
            checkFormat(execute.getProperties());
        } catch (XmlaRefusedException refused) {
            writeRefusal(exchange, target, refused);
            return false;
        }

        EObject result;
        try {
            result = connector.execute(execute, request);
        } catch (XmlaRefusedException refused) {
            writeRefusal(exchange, target, refused);
            return false;
        } catch (XmlaCommandFailedException failed) {
            // Ran and failed, and the session lives: the answer is a result root
            // carrying the error, not a fault that would end the conversation.
            LOGGER.debug("answering with an in-band error", failed);
            exchange.failed(failed.errorCode(), failed.getMessage());
            XmlaMessageCodec.writeExecuteResponse(target, responseHeaders(request, envelope.headers()), null,
                    messagesOf(failed));
            return true;
        }
        if (result instanceof RowStream stream) {
            writeStream(target, responseHeaders(request, envelope.headers()), stream);
            return true;
        }
        XmlaMessageCodec.writeExecuteResponse(target, responseHeaders(request, envelope.headers()), result);
        return true;
    }

    /**
     * A result that comes row by row, written as it comes. Once the first byte is out a failure cannot become a fault
     * any more -- most often the client has gone away -- so it ends the stream and is logged; the stream is closed
     * either way, which ends what it reads from.
     */
    private static void writeStream(OutputStream target, List<EObject> headers,
            RowStream stream) {
        List<RowsetSchemaWriter.Column> columns = stream.columns().stream()
                .map(column -> new RowsetSchemaWriter.Column(column.field(),
                        column.name(), column.xsdType()))
                .toList();
        try {
            XmlaMessageCodec.writeExecuteRowStream(target, headers, columns, stream.rows());
        } catch (XMLStreamException | RuntimeException ended) {
            LOGGER.debug("a row stream ended before its last row: {}", ended.getMessage());
        } finally {
            stream.close();
        }
    }

    /** The {@code <Messages>} a failed-but-answered command is reported with. */
    private static EObject messagesOf(XmlaCommandFailedException failed) {
        return XmlaMessageCodec.errorMessages(failed.errorCode(), failed.description(), failed.source(),
                failed.helpFile());
    }

    /** A connector's deliberate refusal becomes the SOAP fault it means. */
    private static SoapFaultWriter.Kind faultKindOf(XmlaRefusedException refused) {
        return refused.side() == XmlaRefusedException.Side.SERVER
                ? SoapFaultWriter.Kind.SERVER
                : SoapFaultWriter.Kind.CLIENT;
    }

    // --- the in-band Authenticate handshake ---

    /**
     * One round of the specification's security-token handshake.
     * <p>
     * The client's token goes to the {@link InbandAuthenticator}, which answers
     * with another token, the final one with the peer established, or the error for
     * an authentication this server cannot perform.
     * <p>
     * The identity binds to the session, there being no connection to bind it to
     * over HTTP. A client without one gets a session minted before the first round,
     * so a multi-round handshake has a stable key, and carried back in the
     * {@code <Session>} header. With no session handler the handshake is refused
     * rather than silently forgotten.
     */
    private boolean authenticate(SoapEnvelopeReader.Envelope envelope, OutputStream target, XmlaRequest incoming,
            Exchange exchange) throws XMLStreamException {
        if (inband == null || sessions == null) {
            writeFault(exchange, target, SoapFaultWriter.Kind.SERVER,
                    "the authentication method is not supported by this endpoint", ERROR_AUTHENTICATION_UNSUPPORTED);
            return false;
        }
        XmlaRequest request = incoming;
        if (request.sessionId() == null) {
            Optional<String> opened = sessions.beginSession(request);
            opened.ifPresent(sessionId -> exchange.minted = sessionId);
            request = opened.map(request::withSession).orElse(request);
        }
        if (request.sessionId() == null) {
            writeFault(exchange, target, SoapFaultWriter.Kind.SERVER,
                    "the authentication method is not supported by this endpoint", ERROR_AUTHENTICATION_UNSUPPORTED);
            return false;
        }

        Authenticate handshake = (Authenticate) new EcoreXmlReader(EcoreXmlReader.Unknown.SKIP).read(envelope.cursor(),
                ExtPackage.eINSTANCE.getAuthenticate());
        byte[] token = handshake.getSspiHandshake();

        InbandAuthenticator.Result outcome = inband.authenticate(token == null ? new byte[0] : token, request);
        byte[] answer;
        if (outcome instanceof InbandAuthenticator.Result.Continue next) {
            answer = next.token();
        } else if (outcome instanceof InbandAuthenticator.Result.Done done) {
            try {
                sessions.bindIdentity(request.sessionId(), done.identity());
            } catch (XmlaRefusedException refused) {
                // A caller running the handshake against a session that is gone or is
                // somebody else's.
                writeFault(exchange, target, faultKindOf(refused), refused.getMessage(),
                        ERROR_AUTHENTICATION_UNSUPPORTED);
                return false;
            }
            answer = done.token();
        } else {
            String reason = ((InbandAuthenticator.Result.Refused) outcome).reason();
            writeFault(exchange, target, SoapFaultWriter.Kind.CLIENT, reason, ERROR_AUTHENTICATION_UNSUPPORTED);
            return false;
        }

        AuthenticateResponse response = ExtFactory.eINSTANCE.createAuthenticateResponse();
        response.setReturn(ExtFactory.eINSTANCE.createAuthenticateResponseReturn());
        response.getReturn().setSspiHandshake(answer == null ? new byte[0] : answer);

        XMLStreamWriter out = OUTPUT.createXMLStreamWriter(target, "UTF-8");
        SoapEnvelopeWriter.write(out, responseHeaders(request, envelope.headers()),
                body -> new EcoreXmlWriter(EXT).write(body, response, "AuthenticateResponse"));
        out.close();
        return true;
    }

    /**
     * Ties this request and its session together in whichever direction is missing.
     * <p>
     * A caller who proved who they are owns the session: the identity binds to it,
     * so a later caller who merely knows the id cannot step in - and a backend
     * keeps per-session state under it, opened with the roles of whoever opened it.
     * The other direction serves the in-band handshake, which has no connection to
     * hold what it established. A stand-in identity proves nothing, so a session
     * carrying a real one wins over it. A request that ends its session is that
     * session's too: the policy asks who sent it before the session is gone.
     */
    private XmlaRequest restoreIdentity(XmlaRequest request, String ending) {
        String sessionId = request.sessionId() != null ? request.sessionId() : ending;
        if (sessions == null || sessionId == null) {
            return request;
        }
        if (request.isAuthenticated()) {
            if (request.sessionId() != null) {
                sessions.bindIdentity(request.sessionId(),
                        new AuthenticatedIdentity(request.principal(), request.roles(), request.claims()));
            }
            return request;
        }
        return sessions.identityOf(sessionId).map(request::withIdentity).orElse(request);
    }

    /** A refusal as a fault: every error it carries, its code the last one's. */
    private void writeRefusal(Exchange exchange, OutputStream target,
            XmlaRefusedException refused) {
        exchange.failed(refused.errorCode(), refused.getMessage());
        List<SoapFaultWriter.Entry> errors = refused.errors().stream()
                .map(error -> new SoapFaultWriter.Entry(error.code(), error.description())).toList();
        try {
            SoapFaultWriter.write(target, faultKindOf(refused), refused.getMessage(), errors, ERROR_SOURCE);
        } catch (XMLStreamException e) {
            LOGGER.error("could not write the SOAP fault for: {}", refused.getMessage(), e);
        }
    }

    private void writeFault(Exchange exchange, OutputStream target, SoapFaultWriter.Kind kind, String message,
            Long errorCode) {
        exchange.failed(errorCode, message);
        try {
            SoapFaultWriter.write(target, kind, message, errorCode, message, ERROR_SOURCE);
        } catch (XMLStreamException e) {
            LOGGER.error("could not write the SOAP fault for: {}", message, e);
        }
    }

    // --- sessions ---

    /**
     * Closes the session an {@code EndSession} header asked for, now that the
     * request has been served rather than refused. A request that never got past
     * the access policy leaves by exception and does not reach this.
     */
    private void endPending(Exchange exchange, XmlaRequest request) {
        if (exchange.ending != null && sessions != null) {
            sessions.endSession(exchange.ending, request);
            exchange.ending = null;
        }
    }

    private XmlaRequest applySessionHeaders(List<EObject> headers, Exchange exchange) {
        XmlaRequest request = exchange.incoming;
        if (sessions == null) {
            return request;
        }
        boolean beginRequested = false;
        for (EObject header : headers) {
            if (header instanceof SessionHeader sessionHeader) {
                String sessionId = sessionHeader.getSessionId();
                if (!sessions.checkSession(sessionId, request)) {
                    throw XmlaRefusedException.invalidSession(sessionId);
                }
                request = request.withSession(sessionId);
            } else if (header instanceof EndSessionHeader endSessionHeader) {
                String sessionId = endSessionHeader.getSessionId();
                if (!sessions.checkSession(sessionId, request)) {
                    throw XmlaRefusedException.invalidSession(sessionId);
                }
                // Noted, not done: a caller who is then refused must still find the session
                // there on the retry. A client that waits for a 401 before it sends
                // credentials - which is every HTTP client - would otherwise end its own
                // session with the attempt that was rejected.
                exchange.ending = sessionId;
                request = request.withSession(null);
            } else if (header instanceof BeginSessionHeader) {
                beginRequested = true;
            }
        }
        if (beginRequested && request.sessionId() == null) {
            String opened = sessions.beginSession(request)
                    .orElseThrow(XmlaRefusedException::sessionNotOpened);
            exchange.minted = opened;
            request = request.withSession(opened);
        }
        return request;
    }

    /**
     * The headers to answer with: the session id, and the capabilities actually
     * agreed.
     * <p>
     * A successful negotiation is the server echoing the same
     * {@code ProtocolCapabilities} element back. An empty one says "nothing was
     * negotiated", which is true here; answering nothing at all leaves the client
     * guessing whether to keep to plain XML.
     */
    private List<EObject> responseHeaders(XmlaRequest request, List<EObject> requested) {
        List<EObject> headers = new ArrayList<>(2);
        if (request.sessionId() != null) {
            SessionHeader header = SoapFactory.eINSTANCE.createSessionHeader();
            header.setSessionId(request.sessionId());
            headers.add(header);
        }
        for (EObject header : requested) {
            if (header instanceof ProtocolCapabilitiesHeader asked) {
                ProtocolCapabilitiesHeader agreed = SoapFactory.eINSTANCE.createProtocolCapabilitiesHeader();
                for (String wanted : asked.getCapability()) {
                    if (SUPPORTED_CAPABILITIES.contains(wanted)) {
                        agreed.getCapability().add(wanted);
                    }
                }
                headers.add(agreed);
                break;
            }
        }
        return headers;
    }
}
