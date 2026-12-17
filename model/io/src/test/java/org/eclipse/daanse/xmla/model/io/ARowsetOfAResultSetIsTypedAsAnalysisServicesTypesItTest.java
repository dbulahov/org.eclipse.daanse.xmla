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

import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.List;

import org.eclipse.daanse.xmla.model.xmla.RowsetCell;
import org.eclipse.daanse.xmla.model.xmla.RowsetColumn;
import org.eclipse.daanse.xmla.model.xmla.RowsetResult;
import org.junit.jupiter.api.Test;

/**
 * The columns of a result set, e.g. of a DAX query, carry the xsd types Analysis Services gives them: a whole number
 * of 64 bits {@code xsd:long}, TRUE/FALSE {@code xsd:boolean}, a date {@code xsd:dateTime}.
 */
class ARowsetOfAResultSetIsTypedAsAnalysisServicesTypesItTest {

    private static final List<String> LABELS = List.of("[pieces]", "[open]", "[day]", "[share]", "[town]", "[small]");
    private static final int[] TYPES = { Types.BIGINT, Types.BOOLEAN, Types.TIMESTAMP, Types.DOUBLE, Types.VARCHAR,
            Types.INTEGER };
    private static final List<Object> ROW = List.of(7L, true, LocalDateTime.of(2024, 2, 29, 0, 0),
            Double.POSITIVE_INFINITY, "Seiffen", 3);

    @Test
    void wholeNumbersTruthAndDatesHaveTheirTypes() throws Exception {
        RowsetResult rowset = RowsetResults.fromResultSet(resultSet(), -1, true);

        assertThat(rowset.getColumns()).extracting(RowsetColumn::getXsdType).containsExactly("xsd:long",
                "xsd:boolean", "xsd:dateTime", "xsd:double", "xsd:string", "xsd:int");
        assertThat(rowset.getRows().getFirst().getCells()).extracting(RowsetCell::getValue).containsExactly("7",
                "true", "2024-02-29T00:00:00", "INF", "Seiffen", "3");
    }

    private static ResultSet resultSet() {
        ResultSetMetaData metaData = (ResultSetMetaData) Proxy.newProxyInstance(
                ARowsetOfAResultSetIsTypedAsAnalysisServicesTypesItTest.class.getClassLoader(),
                new Class<?>[] { ResultSetMetaData.class }, (proxy, method, args) -> switch (method.getName()) {
                case "getColumnCount" -> LABELS.size();
                case "getColumnLabel", "getColumnName" -> LABELS.get((Integer) args[0] - 1);
                case "getColumnType" -> TYPES[(Integer) args[0] - 1];
                case "getPrecision", "getScale" -> 0;
                case "isNullable" -> ResultSetMetaData.columnNullable;
                default -> throw new UnsupportedOperationException(method.getName());
                });
        int[] position = { 0 };
        return (ResultSet) Proxy.newProxyInstance(
                ARowsetOfAResultSetIsTypedAsAnalysisServicesTypesItTest.class.getClassLoader(),
                new Class<?>[] { ResultSet.class }, (proxy, method, args) -> switch (method.getName()) {
                case "getMetaData" -> metaData;
                case "next" -> ++position[0] == 1;
                case "getObject" -> ROW.get((Integer) args[0] - 1);
                default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
