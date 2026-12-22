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
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.xmla.model.io;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringWriter;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamWriter;

import org.eclipse.daanse.xmla.model.engine.EngineFactory;
import org.eclipse.daanse.xmla.model.engine.Server;
import org.eclipse.daanse.xmla.model.engine.ServerModeEnum;
import org.junit.jupiter.api.Test;

/**
 * The ServerMode of a server definition is an element of the engine/300 namespace, declared on the element itself.
 * AMO reads the elements of a definition by namespace and name.
 */
class TheServerModeStandsInItsOwnNamespaceTest {

    @Test
    void theModeDeclaresTheNamespaceOfEngine300() throws Exception {
        Server server = EngineFactory.eINSTANCE.createServer();
        server.setName("daanse");
        server.setServerMode(ServerModeEnum.MULTIDIMENSIONAL);

        StringWriter text = new StringWriter();
        XMLStreamWriter out = XMLOutputFactory.newInstance().createXMLStreamWriter(text);
        new EcoreXmlWriter(XmlaNamespaces.ENGINE).write(out, server, "Server");
        out.close();

        assertThat(text.toString())
            .contains("<Name>daanse</Name>")
            .contains("<ServerMode xmlns=\"http://schemas.microsoft.com/analysisservices/2011/engine/300\">"
                + "Multidimensional</ServerMode>");
    }
}
