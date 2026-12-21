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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.daanse.xmla.api.AuthenticationRequiredException;
import org.eclipse.daanse.xmla.api.SimpleSessionHandler;
import org.eclipse.daanse.xmla.api.XmlaConnector;
import org.eclipse.daanse.xmla.api.XmlaRequest;
import org.eclipse.daanse.xmla.model.mddataset.MdDatasetFactory;
import org.eclipse.daanse.xmla.model.xmla.Discover;
import org.eclipse.daanse.xmla.model.xmla.Execute;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.Test;

/**
 * Excel ends a session it opened with a credential by a message that carries the
 * session alone, as every other message of that session does: the session says
 * who sent it.
 */
class ASessionEndsWithoutTheCredentialItWasOpenedWithTest {

    private static final Pattern SESSION_ID = Pattern.compile("SessionId=\"([^\"]*)\"");

    private static final String ENVELOPE = """
            <soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">\
            <soap:Header>%s</soap:Header>\
            <soap:Body>%s</soap:Body></soap:Envelope>""";

    private static final String BEGIN = "<BeginSession xmlns=\"urn:schemas-microsoft-com:xml-analysis\"/>";

    /** The message the clients open and end a session with. */
    private static final String EMPTY_STATEMENT = """
            <Execute xmlns="urn:schemas-microsoft-com:xml-analysis">\
            <Command><Statement/></Command>\
            <Properties><PropertyList/></Properties></Execute>""";

    /** The one rowset this policy serves to a caller nobody identified. */
    private static final AccessPolicy GUARDED = new AccessPolicy(true, Set.of("DISCOVER_PROPERTIES"));

    private static final String PROPERTIES = """
            <Discover xmlns="urn:schemas-microsoft-com:xml-analysis">\
            <RequestType>DISCOVER_PROPERTIES</RequestType>\
            <Restrictions><RestrictionList/></Restrictions>\
            <Properties><PropertyList/></Properties></Discover>""";

    private final Sessions sessions = new Sessions();

    private static final class Sessions extends SimpleSessionHandler {

        private final List<String> ended = new ArrayList<>();

        @Override
        protected void onEndSession(String sessionId) {
            ended.add(sessionId);
        }
    }

    private static final class Connector implements XmlaConnector {

        @Override
        public List<EObject> discover(Discover request, XmlaRequest context) {
            return List.of();
        }

        @Override
        public EObject execute(Execute request, XmlaRequest context) {
            return MdDatasetFactory.eINSTANCE.createMdDataset();
        }
    }

    private String send(String headers, String body, XmlaRequest caller) {
        EmfXmlaAdapter adapter = new EmfXmlaAdapter(new Connector(), sessions, null, GUARDED);
        ByteArrayOutputStream answer = new ByteArrayOutputStream();
        adapter.handle(new ByteArrayInputStream(ENVELOPE.formatted(headers, body).getBytes(StandardCharsets.UTF_8)),
                answer, caller);
        return answer.toString(StandardCharsets.UTF_8);
    }

    private static String endSession(String sessionId) {
        return "<EndSession xmlns=\"urn:schemas-microsoft-com:xml-analysis\" SessionId=\"" + sessionId + "\"/>";
    }

    private static String sessionIdOf(String message) {
        Matcher matcher = SESSION_ID.matcher(message);
        return matcher.find() ? matcher.group(1) : null;
    }

    @Test
    void aSessionOpenedWithACredentialIsEndedWithoutOne() {
        Principal analyst = () -> "analyst";
        XmlaRequest withCredential = new XmlaRequest(analyst, Set.of(), Map.of(), "http://localhost/xmla",
                "127.0.0.1");
        String opened = sessionIdOf(send(BEGIN, EMPTY_STATEMENT, withCredential));
        assertThat(opened).as("the session the credential opened").isNotNull();

        String answer = send(endSession(opened), EMPTY_STATEMENT, XmlaRequest.anonymous());

        assertThat(answer).doesNotContain("Fault");
        assertThat(sessions.ended).containsExactly(opened);
    }

    /** Refused, the message ends nothing: the client sends it again with a credential. */
    @Test
    void aRefusedEndSessionLeavesTheSessionOpen() {
        String opened = sessionIdOf(send(BEGIN, PROPERTIES, XmlaRequest.anonymous()));
        assertThat(opened).as("the session nobody identified opened").isNotNull();

        assertThatThrownBy(() -> send(endSession(opened), EMPTY_STATEMENT, XmlaRequest.anonymous()))
                .isInstanceOf(AuthenticationRequiredException.class);
        assertThat(sessions.ended).as("the session is there for the retry").isEmpty();
    }
}
