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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.daanse.xmla.api.SimpleSessionHandler;
import org.eclipse.daanse.xmla.api.XmlaConnector;
import org.eclipse.daanse.xmla.api.XmlaRequest;
import org.eclipse.daanse.xmla.api.XmlaSessionRequest;
import org.eclipse.daanse.xmla.model.xmla.Discover;
import org.eclipse.daanse.xmla.model.xmla.Execute;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.Test;

/**
 * Every Discover and Execute a session sends is kept in that session: what it asked, the properties that change an
 * answer, the client's request id, and how it was answered, a refusal with its number. A request in no session is
 * kept nowhere.
 */
class EveryRequestIsRecordedInItsSessionTest {

    private static final Pattern SESSION_ID = Pattern.compile("SessionId=\"([^\"]*)\"");

    private static final String ENVELOPE = """
            <soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">\
            <soap:Header>%s</soap:Header>\
            <soap:Body>%s</soap:Body></soap:Envelope>""";

    private static final String BEGIN = "<BeginSession xmlns=\"urn:schemas-microsoft-com:xml-analysis\"/>";

    private static final String CUBES = """
            <Discover xmlns="urn:schemas-microsoft-com:xml-analysis">\
            <RequestType>MDSCHEMA_CUBES</RequestType>\
            <Restrictions><RestrictionList><CATALOG_NAME>Shop</CATALOG_NAME><CUBE_NAME>Sales</CUBE_NAME>\
            </RestrictionList></Restrictions>\
            <Properties><PropertyList><Catalog>Shop</Catalog><Format>Tabular</Format>\
            <DbpropMsmdRequestID>call-7</DbpropMsmdRequestID><Timeout>30</Timeout></PropertyList></Properties>\
            </Discover>""";

    private static final String STATEMENT = """
            <Execute xmlns="urn:schemas-microsoft-com:xml-analysis">\
            <Command><Statement>SELECT FROM [Sales]</Statement></Command>\
            <Properties><PropertyList><Catalog>Shop</Catalog><Content>SchemaData</Content></PropertyList>\
            </Properties></Execute>""";

    private static final String REFUSED = """
            <Execute xmlns="urn:schemas-microsoft-com:xml-analysis">\
            <Command><Statement>SELECT FROM [Sales]</Statement></Command>\
            <Properties><PropertyList><Content>Everything</Content></PropertyList></Properties></Execute>""";

    private final Sessions sessions = new Sessions();

    private static final class Sessions extends SimpleSessionHandler {
    }

    private static final XmlaConnector STUB = new XmlaConnector() {
        @Override
        public List<EObject> discover(Discover request, XmlaRequest context) {
            return List.of();
        }

        @Override
        public EObject execute(Execute request, XmlaRequest context) {
            return null;
        }
    };

    private String send(String headers, String body) {
        EmfXmlaAdapter adapter = new EmfXmlaAdapter(STUB, sessions, null);
        ByteArrayOutputStream answer = new ByteArrayOutputStream();
        adapter.handle(new ByteArrayInputStream(ENVELOPE.formatted(headers, body).getBytes(StandardCharsets.UTF_8)),
                answer, XmlaRequest.anonymous());
        return answer.toString(StandardCharsets.UTF_8);
    }

    private String opened() {
        Matcher matcher = SESSION_ID.matcher(send(BEGIN, CUBES));
        assertThat(matcher.find()).as("a session was opened").isTrue();
        return matcher.group(1);
    }

    private static String in(String sessionId) {
        return "<Session xmlns=\"urn:schemas-microsoft-com:xml-analysis\" SessionId=\"" + sessionId + "\"/>";
    }

    private List<XmlaSessionRequest> requestsOf(String sessionId) {
        return sessions.session(sessionId).orElseThrow().requests();
    }

    @Test
    void aDiscoverIsKeptWithWhatItAsked() {
        String session = opened();
        send(in(session), CUBES);

        XmlaSessionRequest kept = requestsOf(session).getLast();
        assertThat(kept.method()).as("the method").isEqualTo("Discover");
        assertThat(kept.requestType()).as("the request type").isEqualTo("MDSCHEMA_CUBES");
        assertThat(kept.restrictions()).as("the restrictions in the order sent").containsExactly(
                Map.entry("CATALOG_NAME", "Shop"), Map.entry("CUBE_NAME", "Sales"));
        assertThat(kept.catalog()).as("the Catalog property").isEqualTo("Shop");
        assertThat(kept.properties()).as("the properties that change an answer, and no other")
                .containsExactly(Map.entry("Format", "Tabular"));
        assertThat(kept.requestId()).as("the client's request id").isEqualTo("call-7");
        assertThat(kept.succeeded()).as("answered without an error").isTrue();
        assertThat(kept.endedAt()).as("it ended when or after it started").isAfterOrEqualTo(kept.startedAt());
    }

    @Test
    void theRequestThatOpenedTheSessionIsItsFirst() {
        String session = opened();

        assertThat(requestsOf(session)).as("the request that opened the session")
                .extracting(XmlaSessionRequest::requestType).containsExactly("MDSCHEMA_CUBES");
    }

    @Test
    void anExecuteIsKeptWithItsStatement() {
        String session = opened();
        send(in(session), STATEMENT);

        XmlaSessionRequest kept = requestsOf(session).getLast();
        assertThat(kept.method()).as("the method").isEqualTo("Execute");
        assertThat(kept.requestType()).as("the command").isEqualTo("Statement");
        assertThat(kept.commandText()).as("the statement").isEqualTo("SELECT FROM [Sales]");
        assertThat(kept.properties()).as("the properties that change an answer")
                .containsExactly(Map.entry("Content", "SchemaData"));
        assertThat(kept.restrictions()).as("an Execute has no restrictions").isEmpty();
    }

    @Test
    void aRefusalIsKeptWithItsNumber() {
        String session = opened();
        send(in(session), REFUSED);

        XmlaSessionRequest kept = requestsOf(session).getLast();
        assertThat(kept.succeeded()).as("a refused request did not succeed").isFalse();
        assertThat(kept.errorCode()).as("the number it was refused with").isEqualTo(0xC10C0023L);
        assertThat(kept.error()).as("the words it was refused with").contains("Everything");
    }

    @Test
    void aRequestInNoSessionIsKeptNowhere() {
        String session = opened();
        send("", CUBES);

        assertThat(requestsOf(session)).as("only the requests of the session itself").hasSize(1);
    }
}
