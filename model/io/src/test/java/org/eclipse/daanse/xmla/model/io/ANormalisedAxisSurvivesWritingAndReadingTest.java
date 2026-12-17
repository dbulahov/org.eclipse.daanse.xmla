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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

import org.eclipse.daanse.xmla.model.mddataset.Axis;
import org.eclipse.daanse.xmla.model.mddataset.MdDataset;
import org.eclipse.daanse.xmla.model.mddataset.MemberType;
import org.eclipse.daanse.xmla.model.mddataset.MembersType;
import org.eclipse.daanse.xmla.model.msxmla.MsXmlaFactory;
import org.eclipse.daanse.xmla.model.msxmla.NormTupleSet;
import org.eclipse.daanse.xmla.model.msxmla.NormTupleSetMembersLookup;
import org.eclipse.daanse.xmla.model.msxmla.NormTuplesType;
import org.eclipse.daanse.xmla.model.msxmla.NormTuplesTypeNormTuple;
import org.eclipse.daanse.xmla.model.msxmla.NormTuplesTypeNormTupleMemberRef;
import org.junit.jupiter.api.Test;

/**
 * An axis in the normalised form of [MS-SSAS] 2.2.4.1.1.2.1.1.6, as bit 0x01 of DbpropMsmdOptimizeResponse asks for
 * it: the tuples as references into one list of members per position of the tuple. Written, it stands in the
 * msxmla namespace with its lookup members in the dataset namespace, as Analysis Services writes it; read back, it
 * is the same set.
 */
class ANormalisedAxisSurvivesWritingAndReadingTest {

    private static final String MSXMLA = "http://schemas.microsoft.com/analysisservices/2003/xmla";
    private static final String MDDATASET = "urn:schemas-microsoft-com:xml-analysis:mddataset";

    /** Two cities by two years, the second city first: ordinals into a lookup of two members each. */
    static NormTupleSet citiesByYears() {
        MsXmlaFactory factory = MsXmlaFactory.eINSTANCE;
        NormTupleSet set = factory.createNormTupleSet();
        NormTuplesType tuples = factory.createNormTuplesType();
        int[][] ordinals = { { 0, 0 }, { 0, 1 }, { 1, 0 }, { 1, 1 } };
        for (int[] tuple : ordinals) {
            NormTuplesTypeNormTuple normTuple = factory.createNormTuplesTypeNormTuple();
            for (int ordinal : tuple) {
                NormTuplesTypeNormTupleMemberRef reference = factory.createNormTuplesTypeNormTupleMemberRef();
                reference.setMemberOrdinal(ordinal);
                reference.setMemberDispInfo(ordinal == 0 ? 0 : 0x20000);
                normTuple.getMemberRef().add(reference);
            }
            tuples.getNormTuple().add(normTuple);
        }
        set.setNormTuples(tuples);
        NormTupleSetMembersLookup lookup = factory.createNormTupleSetMembersLookup();
        lookup.getMembers().add(members(Datasets.member("[Store].[City]", "[Store].[City].[Jena]"),
                Datasets.member("[Store].[City]", "[Store].[City].[Lyon]")));
        lookup.getMembers().add(members(Datasets.member("[Ordered].[Year]", "[Ordered].[Year].[2024]"),
                Datasets.member("[Ordered].[Year]", "[Ordered].[Year].[2025]")));
        set.setMembersLookup(lookup);
        return set;
    }

    private static MembersType members(MemberType... members) {
        MembersType list = Datasets.FACTORY.createMembersType();
        list.getMember().addAll(List.of(members));
        return list;
    }

    private static MdDataset withNormalisedRows() {
        MdDataset dataset = Datasets.withSlicer(null, null);
        Axis rows = Datasets.FACTORY.createAxis();
        rows.setName("Axis1");
        rows.getSetType().add(citiesByYears());
        dataset.getAxes().getAxis().add(rows);
        return dataset;
    }

    @Test
    void theSetIsReadBackAsItWasWritten() {
        MdDataset read = (MdDataset) Datasets.roundTrip(withNormalisedRows());

        Axis rows = Datasets.axis(read, "Axis1");
        assertThat(rows.getSetType()).as("the sets of the rows").hasSize(1).first().isInstanceOf(NormTupleSet.class);
        NormTupleSet set = (NormTupleSet) rows.getSetType().get(0);
        List<List<Integer>> ordinals = new ArrayList<>();
        for (NormTuplesTypeNormTuple tuple : set.getNormTuples().getNormTuple()) {
            ordinals.add(tuple.getMemberRef().stream().map(NormTuplesTypeNormTupleMemberRef::getMemberOrdinal).toList());
        }
        assertThat(ordinals).containsExactly(List.of(0, 0), List.of(0, 1), List.of(1, 0), List.of(1, 1));
        assertThat(set.getNormTuples().getNormTuple().get(1).getMemberRef().get(1).getMemberDispInfo())
                .isEqualTo(0x20000);
        assertThat(set.getMembersLookup().getMembers()).hasSize(2);
        assertThat(set.getMembersLookup().getMembers().get(1).getMember()).extracting(Datasets::uniqueName)
                .containsExactly("[Ordered].[Year].[2024]", "[Ordered].[Year].[2025]");
        assertThat(set.getMembersLookup().getMembers().get(0).getMember().get(0).getHierarchy())
                .isEqualTo("[Store].[City]");
    }

    @Test
    void theSetStandsInTheMsxmlaNamespaceAndItsMembersInTheDatasetNamespace() throws Exception {
        ByteArrayOutputStream written = new ByteArrayOutputStream();
        XmlaMessageCodec.writeExecuteResponse(written, List.of(), withNormalisedRows());

        XMLStreamReader in = XMLInputFactory.newFactory()
                .createXMLStreamReader(new ByteArrayInputStream(written.toByteArray()));
        List<String> seen = new ArrayList<>();
        while (in.hasNext()) {
            if (in.next() == XMLStreamConstants.START_ELEMENT) {
                String name = in.getLocalName();
                if (List.of("NormTupleSet", "NormTuples", "NormTuple", "MemberRef", "MemberOrdinal", "MemberDispInfo",
                        "MembersLookup", "Members", "Member").contains(name)) {
                    // Every one, not only the first: the lookup of the second position is where a
                    // namespace declared once and then taken for granted goes missing.
                    seen.add(name);
                    String expected = List.of("Members", "Member").contains(name) ? MDDATASET : MSXMLA;
                    assertThat(in.getNamespaceURI()).as("the namespace of " + name + " number "
                            + seen.stream().filter(name::equals).count()).isEqualTo(expected);
                }
            }
        }
        assertThat(seen).as("the elements written").contains("NormTupleSet", "MemberOrdinal", "MembersLookup",
                "Members");
        assertThat(written.toString(StandardCharsets.UTF_8)).isNotEmpty();
    }
}
