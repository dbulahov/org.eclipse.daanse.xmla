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
 */
package org.eclipse.daanse.xmla.model.io;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * A column every row has a value of - a member's name, as Analysis Services answers a DAX query - is declared without
 * {@code minOccurs}; a column that may be empty with {@code minOccurs="0"}. The tonnes of salt of the works on the
 * Saale.
 */
class ARequiredColumnIsDeclaredWithoutMinOccursTest {

    private static final String XSD = "http://www.w3.org/2001/XMLSchema";

    @Test
    void onlyAColumnThatMayBeEmptyHasMinOccurs() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        XmlaMessageCodec.writeExecuteResponse(out, List.of(), RowsetResults.fromResultSet(resultSet(), -1, true));
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document answer = factory.newDocumentBuilder().parse(new ByteArrayInputStream(out.toByteArray()));

        Map<String, String> minOccurs = new HashMap<>();
        NodeList declared = answer.getElementsByTagNameNS(XSD, "element");
        for (int i = 0; i < declared.getLength(); i++) {
            Element element = (Element) declared.item(i);
            String field = element.getAttributeNS("urn:schemas-microsoft-com:xml-sql", "field");
            if (!field.isEmpty()) {
                minOccurs.put(field, element.hasAttribute("minOccurs") ? element.getAttribute("minOccurs") : null);
            }
        }
        assertThat(minOccurs).containsEntry("Works[Town]", null).containsEntry("[tonnes]", "0");
    }

    private static ResultSet resultSet() {
        ResultSetMetaData metaData = (ResultSetMetaData) Proxy.newProxyInstance(
                ARequiredColumnIsDeclaredWithoutMinOccursTest.class.getClassLoader(),
                new Class<?>[] { ResultSetMetaData.class }, (proxy, method, args) -> switch (method.getName()) {
                case "getColumnCount" -> 2;
                case "getColumnLabel", "getColumnName" -> (int) args[0] == 1 ? "Works[Town]" : "[tonnes]";
                case "getColumnType" -> (int) args[0] == 1 ? Types.VARCHAR : Types.BIGINT;
                case "isNullable" -> (int) args[0] == 1 ? ResultSetMetaData.columnNoNulls
                        : ResultSetMetaData.columnNullable;
                case "getPrecision", "getScale" -> 0;
                default -> throw new UnsupportedOperationException(method.getName());
                });
        int[] position = { 0 };
        return (ResultSet) Proxy.newProxyInstance(ARequiredColumnIsDeclaredWithoutMinOccursTest.class.getClassLoader(),
                new Class<?>[] { ResultSet.class }, (proxy, method, args) -> switch (method.getName()) {
                case "getMetaData" -> metaData;
                case "next" -> ++position[0] <= 1;
                case "getObject" -> (int) args[0] == 1 ? "Bad Kösen" : 30L;
                case "getString" -> (int) args[0] == 1 ? "Bad Kösen" : "30";
                case "getLong" -> 30L;
                case "wasNull" -> false;
                default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
