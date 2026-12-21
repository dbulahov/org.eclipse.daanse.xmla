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

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.XMLStreamWriter;

import org.eclipse.daanse.xmla.model.engine.EngineFactory;
import org.eclipse.daanse.xmla.model.engine.EnginePackage;
import org.eclipse.daanse.xmla.model.engine.MeasureGroup;
import org.eclipse.daanse.xmla.model.engine.RegularMeasureGroupDimension;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * A subtype of an abstract ASSL type keeps the element name of the feature and
 * names itself by {@code xsi:type}, as a recorded Analysis Services writes
 * {@code <Dimension xsi:type="RegularMeasureGroupDimension">}. AMO builds the
 * object from that attribute and refuses an abstract type without it.
 */
class AnAsslSubtypeIsNamedByXsiTypeTest {

    private static final EngineFactory ENGINE = EngineFactory.eINSTANCE;

    private static String text(MeasureGroup group) throws Exception {
        StringWriter out = new StringWriter();
        XMLStreamWriter writer = XMLOutputFactory.newInstance().createXMLStreamWriter(out);
        new EcoreXmlWriter(XmlaNamespaces.ENGINE).write(writer, group, "MeasureGroup");
        writer.flush();
        return out.toString();
    }

    private static Element written(MeasureGroup group) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(text(group))))
                .getDocumentElement();
    }

    private static MeasureGroup abflussByTagAndMessstelle() {
        MeasureGroup group = ENGINE.createMeasureGroup();
        group.setName("Abfluss");
        group.setId("Abfluss");
        for (String cubeDimension : List.of("Messstelle", "Tag")) {
            RegularMeasureGroupDimension dimension = ENGINE.createRegularMeasureGroupDimension();
            dimension.setCubeDimensionID(cubeDimension);
            group.getDimensions().add(dimension);
        }
        return group;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> children = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && element.getLocalName().equals(name)) {
                children.add(element);
            }
        }
        return children;
    }

    @Test
    void aMeasureGroupDimensionIsADimensionOfItsType() throws Exception {
        List<Element> dimensions = children(children(written(abflussByTagAndMessstelle()), "Dimensions").getFirst(),
                "Dimension");

        assertThat(dimensions).as("each under the element name of the feature").hasSize(2);
        for (Element dimension : dimensions) {
            assertThat(dimension.getNamespaceURI()).isEqualTo(XmlaNamespaces.ENGINE);
            String type = dimension.getAttributeNS(XmlaNamespaces.XSI, "type");
            int colon = type.indexOf(':');
            assertThat(type.substring(colon + 1)).isEqualTo("RegularMeasureGroupDimension");
            assertThat(dimension.lookupNamespaceURI(colon < 0 ? null : type.substring(0, colon)))
                    .as("the type is one of the engine namespace").isEqualTo(XmlaNamespaces.ENGINE);
            assertThat(children(dimension, "CubeDimensionID")).hasSize(1);
        }
    }

    /** Read back, the element is the subtype its xsi:type names. */
    @Test
    void theTypeIsReadBack() throws Exception {
        XMLStreamReader in = XMLInputFactory.newInstance()
                .createXMLStreamReader(new StringReader(text(abflussByTagAndMessstelle())));
        in.nextTag();

        MeasureGroup read = (MeasureGroup) new EcoreXmlReader(EcoreXmlReader.Unknown.FAIL).read(in,
                EnginePackage.Literals.MEASURE_GROUP);

        assertThat(read.getDimensions()).hasSize(2).allSatisfy(dimension -> assertThat(dimension)
                .isInstanceOf(RegularMeasureGroupDimension.class));
        assertThat(read.getDimensions()).extracting(dimension -> ((RegularMeasureGroupDimension) dimension)
                .getCubeDimensionID()).containsExactly("Messstelle", "Tag");
    }
}
