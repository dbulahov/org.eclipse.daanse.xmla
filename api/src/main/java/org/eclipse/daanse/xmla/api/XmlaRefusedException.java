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

import java.util.List;

/**
 * A connector refusing a request on purpose, with the words the client should
 * read.
 * <p>
 * The transport writes this as a SOAP fault before any response byte, which is
 * what distinguishes it from an ordinary exception: the refusal is the answer,
 * not an accident. A connector uses it where a live server refuses too - a
 * request type nothing serves, an operation a backend does not offer - so the
 * client sees the same shape of no it would see from the real thing.
 */
public class XmlaRefusedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Whose fault the refusal is, in SOAP's two-sided sense. */
    public enum Side {
        CLIENT, SERVER
    }

    /**
     * One error of a refusal, as the fault's {@code detail} lists it.
     *
     * @param code        the unsigned 32-bit number Analysis Services gives it
     * @param description its sentence
     */
    public record Error(long code, String description) {
    }

    private final Side side;

    private final List<Error> errors;

    /** A refusal this server has no Analysis Services number for: the fault then carries no {@code Error} element. */
    public XmlaRefusedException(Side side, String message) {
        this(side, null, message);
    }

    /**
     * A refusal with the number Analysis Services answers the same refusal with.
     * <p>
     * The number is what the client sees as {@code ErrorCode}, and the transport writes the fault code in the form
     * SSAS uses for it, {@code XMLAnalysisError.0x<hex>}. Only the number Analysis Services gives the same refusal
     * belongs here; a refusal it has no number for keeps the other constructor rather than an invented code.
     *
     * @param errorCode the unsigned 32-bit number, e.g. {@code 0xC1140002L}; {@code null} for none
     */
    public XmlaRefusedException(Side side, Long errorCode, String message) {
        super(message);
        this.side = side;
        this.errors = errorCode == null ? List.of() : List.of(new Error(errorCode, message));
    }

    /**
     * A refusal Analysis Services answers with several errors -- an event number it does not know is a range error and
     * then a parse error naming where the number stood. The fault lists them in this order; its code and its
     * {@code faultstring} are the last one's, as there.
     *
     * @param errors at least one
     */
    public XmlaRefusedException(Side side, List<Error> errors) {
        super(errors.getLast().description());
        this.side = side;
        this.errors = List.copyOf(errors);
    }

    /**
     * The refusal for a request type nothing serves, in the words a live server
     * uses.
     * <p>
     * The wording lives here so a connector never has to author SOAP fault prose:
     * it states what it cannot do, and the sentence a client sees is the
     * transport's business, kept in one place with the rest of the fault
     * vocabulary.
     */
    public static XmlaRefusedException unknownRequestType(String requestType) {
        return new XmlaRefusedException(Side.CLIENT, List.of(unknownRequestTypeError(requestType)));
    }

    /** The number Analysis Services gives a request type it does not recognise. */
    private static final long REQUEST_TYPE_NOT_RECOGNIZED = 0xC10C0021L;

    /** The number Analysis Services gives the place in the request where it stopped reading. */
    private static final long PARSE_ERROR = 0xC10F0014L;

    /**
     * The refusal of a request type, as Analysis Services answers it when it reads the request: the request type it
     * does not know, then where in the request that stood -- the column of the last character of the element.
     *
     * @param line   the line the element ends on, from 1
     * @param column the column of its last character, from 1
     */
    public static XmlaRefusedException unknownRequestType(String requestType, int line, int column) {
        return new XmlaRefusedException(Side.CLIENT, List.of(unknownRequestTypeError(requestType),
                new Error(PARSE_ERROR, "An error occurred while parsing the 'RequestType' element at line " + line
                        + ", column " + column + " ('urn:schemas-microsoft-com:xml-analysis' namespace) under "
                        + "Envelope/Body/Discover/RequestType.")));
    }

    private static Error unknownRequestTypeError(String requestType) {
        return new Error(REQUEST_TYPE_NOT_RECOGNIZED,
                "XML for Analysis parser: The '" + requestType + "' request type was not recognized by the server.");
    }

    /** The number Analysis Services refuses a session it does not hold with. */
    private static final long SESSION_NOT_FOUND = 0xC10C000AL;

    /**
     * The refusal [MS-SSAS] 3.1.3.1 demands for a {@code Session} or
     * {@code EndSession} header the server does not honour, in the number and
     * words Analysis Services answers both with.
     * <p>
     * The specification collapses "not valid" and "has timed out" into one answer,
     * and so does Analysis Services.
     */
    public static XmlaRefusedException invalidSession(String sessionId) {
        return new XmlaRefusedException(Side.CLIENT, SESSION_NOT_FOUND, "XML for Analysis parser: The '" + sessionId
                + "' session ID cannot be found. Either the session does not exist or it has already expired.");
    }

    /** The number Analysis Services refuses a property value it does not know with. */
    private static final long PROPERTY_VALUE_NOT_VALID = 0xC10C0023L;

    /**
     * The refusal of a value a property does not take, in the number and words Analysis Services uses for an unknown
     * {@code Content}.
     *
     * @param property the property's name as the request spells it
     * @param value    the value the request gave
     */
    public static XmlaRefusedException invalidPropertyValue(String property, String value) {
        return new XmlaRefusedException(Side.CLIENT, PROPERTY_VALUE_NOT_VALID, "XML for Analysis parser: The '" + value
                + "' value of the '" + property + "' XML for Analysis property is not valid.");
    }

    /** The number Analysis Services refuses a database it does not have, or the caller may not use, with. */
    private static final long NO_DATABASE = 0xC1180001L;

    /**
     * The refusal of a catalog this server does not have or the caller may not use, in the number and words of
     * Analysis Services, which tells the two apart no more than this does.
     *
     * @param user    the caller's name as the server knows it
     * @param catalog the catalog the request names
     */
    public static XmlaRefusedException noDatabase(String user, String catalog) {
        return new XmlaRefusedException(Side.CLIENT, NO_DATABASE, "Either the user, '" + user
                + "', does not have access to the '" + catalog + "' database, or the database does not exist.");
    }

    /** The number Analysis Services refuses a cube a statement names but the catalog does not have with. */
    private static final long NO_CUBE = 0xC10A0004L;

    /** The refusal of a cube the catalog does not have, in the number and words of Analysis Services. */
    public static XmlaRefusedException noCube(String cube) {
        return new XmlaRefusedException(Side.CLIENT, NO_CUBE, "The " + cube + " cube does not exist.");
    }

    /** The number Analysis Services refuses a statement it cannot parse with. */
    private static final long SYNTAX = 0xC10E0002L;

    /**
     * The refusal of a statement that cannot be parsed, in the number and words of Analysis Services: where the
     * parse stopped, the token it stopped at and the statement.
     *
     * @param line      the line the token begins on, from 1
     * @param column    the column the token begins at, from 1
     * @param token     the token the parse stopped at
     * @param statement the statement as the request sent it
     */
    public static XmlaRefusedException syntaxError(int line, int column, String token, String statement) {
        return new XmlaRefusedException(Side.CLIENT, SYNTAX, "Query (" + line + ", " + column
                + ") Parser: The syntax for '" + token + "' is incorrect. (" + statement + ").");
    }

    /** A {@code BeginSession} this server will not answer with a session. */
    public static XmlaRefusedException sessionNotOpened() {
        return new XmlaRefusedException(Side.SERVER, "XML for Analysis parser: The server declined to open a session.");
    }

    public Side side() {
        return side;
    }

    /**
     * The Analysis Services number of this refusal -- of its last error where it has several -- or {@code null} when
     * this server has none for it.
     */
    public Long errorCode() {
        return errors.isEmpty() ? null : errors.getLast().code();
    }

    /** The errors of this refusal in the order the fault lists them; none when this server has no number for it. */
    public List<Error> errors() {
        return errors;
    }
}
