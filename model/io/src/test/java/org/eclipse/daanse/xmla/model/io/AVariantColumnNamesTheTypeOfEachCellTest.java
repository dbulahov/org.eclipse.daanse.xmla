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
package org.eclipse.daanse.xmla.model.io;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.eclipse.daanse.xmla.model.xmla.RowsetCell;
import org.eclipse.daanse.xmla.model.xmla.RowsetResult;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * A column whose values vary in type - a measure's, as Analysis Services answers a DAX query - is declared without a
 * type, and each cell names its own as {@code xsi:type}: ADOMD.NET then gives the column as {@code Object} and each
 * value as its type says. The takings of a bakery in Meißen.
 */
class AVariantColumnNamesTheTypeOfEachCellTest {

    private static final String XSI = "http://www.w3.org/2001/XMLSchema-instance";
    private static final String ROWSET = "urn:schemas-microsoft-com:xml-analysis:rowset";
    private static final String XSD = "http://www.w3.org/2001/XMLSchema";

    private static final List<Object> VALUES = Arrays.asList(new BigDecimal("1234.5000"), 7L, 0.25, null, "closed",
            true, LocalDateTime.of(2026, 12, 14, 6, 0));

    @Test
    void theColumnIsUntypedAndEachCellTyped() throws Exception {
        RowsetResult rowset = RowsetResults.fromResultSet(resultSet(), -1, true);

        assertThat(rowset.getColumns().getFirst().getXsdType()).isNull();
        assertThat(rowset.getRows()).hasSize(VALUES.size());
        assertThat(rowset.getRows()).flatExtracting(r -> r.getCells()).extracting(RowsetCell::getXsiType)
                .containsExactly("xsd:decimal", "xsd:long", "xsd:double", "xsd:string", "xsd:boolean",
                        "xsd:dateTime");
    }

    @Test
    void theAnswerDeclaresNoTypeAndWritesEachCellsType() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        XmlaMessageCodec.writeExecuteResponse(out, List.of(), RowsetResults.fromResultSet(resultSet(), -1, true));
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document answer = factory.newDocumentBuilder().parse(new ByteArrayInputStream(out.toByteArray()));

        NodeList declared = answer.getElementsByTagNameNS(XSD, "element");
        Element takings = null;
        for (int i = 0; i < declared.getLength(); i++) {
            Element element = (Element) declared.item(i);
            if ("[takings]".equals(element.getAttributeNS("urn:schemas-microsoft-com:xml-sql", "field"))) {
                takings = element;
            }
        }
        assertThat(takings).as("the column's declaration").isNotNull();
        assertThat(takings.hasAttribute("type")).as("a declared type").isFalse();

        NodeList cells = answer.getElementsByTagNameNS(ROWSET, takings.getAttribute("name"));
        List<String> types = new ArrayList<>();
        for (int i = 0; i < cells.getLength(); i++) {
            Element cell = (Element) cells.item(i);
            String type = cell.getAttributeNS(XSI, "type");
            // the prefix resolves to XML Schema, as ADOMD.NET demands
            assertThat(cell.lookupNamespaceURI(type.substring(0, type.indexOf(':')))).isEqualTo(XSD);
            types.add(type);
        }
        assertThat(types).containsExactly("xsd:decimal", "xsd:long", "xsd:double", "xsd:string", "xsd:boolean",
                "xsd:dateTime");
    }

    private static ResultSet resultSet() {
        ResultSetMetaData metaData = (ResultSetMetaData) Proxy.newProxyInstance(
                AVariantColumnNamesTheTypeOfEachCellTest.class.getClassLoader(),
                new Class<?>[] { ResultSetMetaData.class }, (proxy, method, args) -> switch (method.getName()) {
                case "getColumnCount" -> 1;
                case "getColumnLabel", "getColumnName" -> "[takings]";
                case "getColumnType" -> Types.JAVA_OBJECT;
                case "getPrecision", "getScale" -> 0;
                case "isNullable" -> ResultSetMetaData.columnNullable;
                default -> throw new UnsupportedOperationException(method.getName());
                });
        int[] position = { 0 };
        return (ResultSet) Proxy.newProxyInstance(AVariantColumnNamesTheTypeOfEachCellTest.class.getClassLoader(),
                new Class<?>[] { ResultSet.class }, (proxy, method, args) -> switch (method.getName()) {
                case "getMetaData" -> metaData;
                case "next" -> ++position[0] <= VALUES.size();
                case "getObject" -> VALUES.get(position[0] - 1);
                default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
