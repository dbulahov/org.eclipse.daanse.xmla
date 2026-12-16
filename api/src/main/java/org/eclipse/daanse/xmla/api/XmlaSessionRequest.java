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
package org.eclipse.daanse.xmla.api;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One request a session served, as the transport saw it: what was asked, when, and how it was answered.
 *
 * @param ordinal      the request's place in its session, from one; {@code 0} until the session numbers it
 * @param method       {@code Discover} or {@code Execute}
 * @param requestType  the request type of a Discover, the command of an Execute ({@code Statement}, ...); {@code null}
 *                     where the request did not say one the server could read
 * @param catalog      the {@code Catalog} property, or {@code null}
 * @param restrictions the restrictions of a Discover in the order sent; empty for an Execute
 * @param properties   the properties that change an answer, in the order of the model
 * @param requestId    the {@code DbpropMsmdRequestID} the client sent, or {@code null}
 * @param commandText  the statement of an Execute, cut at {@link #KEPT_TEXT} characters; {@code null} for a Discover
 * @param startedAt    when the transport began to serve it
 * @param endedAt      when its answer was written
 * @param errorCode    the number of the error it was answered with, or {@code null}
 * @param error        the description of that error, or {@code null} when it was answered without one
 */
public record XmlaSessionRequest(long ordinal, String method, String requestType, String catalog,
        Map<String, String> restrictions, Map<String, String> properties, String requestId, String commandText,
        Instant startedAt, Instant endedAt, Long errorCode, String error) {

    /** The longest statement a request keeps, so that a session's requests stay within bounded memory. */
    public static final int KEPT_TEXT = 65_536;

    public XmlaSessionRequest {
        restrictions = restrictions == null ? Map.of() : Collections.unmodifiableMap(
                new LinkedHashMap<>(restrictions));
        properties = properties == null ? Map.of() : Collections.unmodifiableMap(
                new LinkedHashMap<>(properties));
        if (commandText != null && commandText.length() > KEPT_TEXT) {
            commandText = commandText.substring(0, KEPT_TEXT);
        }
    }

    /** Whether it was answered without an error. */
    public boolean succeeded() {
        return error == null && errorCode == null;
    }

    /** This request at its place in the session. */
    XmlaSessionRequest numbered(long place) {
        return new XmlaSessionRequest(place, method, requestType, catalog, restrictions, properties, requestId,
                commandText, startedAt, endedAt, errorCode, error);
    }
}
