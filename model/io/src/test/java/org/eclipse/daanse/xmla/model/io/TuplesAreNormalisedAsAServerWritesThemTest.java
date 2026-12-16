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

import java.util.List;

import org.assertj.core.groups.Tuple;
import org.eclipse.daanse.xmla.model.mddataset.CellProperty;
import org.eclipse.daanse.xmla.model.mddataset.MemberType;
import org.eclipse.daanse.xmla.model.mddataset.TuplesType;
import org.eclipse.daanse.xmla.model.msxmla.NormTupleSet;
import org.eclipse.daanse.xmla.model.msxmla.NormTuplesTypeNormTupleMemberRef;
import org.junit.jupiter.api.Test;

/**
 * Tuples written normalised, as a server writes them for bit 0x01 of DbpropMsmdOptimizeResponse: per position the
 * members once, in the order they first appear and without their display information; each tuple the ordinals of
 * its members, with the display information it had there. Read back as tuples they are the tuples written.
 */
class TuplesAreNormalisedAsAServerWritesThemTest {

    private static MemberType member(String hierarchy, String uniqueName, int displayInfo) {
        MemberType member = Datasets.member(hierarchy, uniqueName);
        CellProperty info = Datasets.FACTORY.createCellProperty();
        info.setTagName("DisplayInfo");
        info.setValue(String.valueOf(displayInfo));
        member.getAny().add(info);
        return member;
    }

    /** Two cities, the first twice, by the revenue: the city's display information changes with its neighbour. */
    private static TuplesType citiesByRevenue() {
        return Datasets.tuples(
                List.of(member("[Store].[City]", "[Store].[City].[Jena]", 0), member("[Measures]", "[Measures].[Revenue]", 0)),
                List.of(member("[Store].[City]", "[Store].[City].[Jena]", 0x20000), member("[Measures]", "[Measures].[Revenue]", 0)),
                List.of(member("[Store].[City]", "[Store].[City].[Lyon]", 0), member("[Measures]", "[Measures].[Revenue]", 0)));
    }

    @Test
    void eachPositionListsItsMembersOnceInTheOrderTheyAppear() {
        NormTupleSet set = NormalisedAxes.normalised(citiesByRevenue());

        assertThat(set.getMembersLookup().getMembers()).hasSize(2);
        assertThat(set.getMembersLookup().getMembers().get(0).getMember()).extracting(Datasets::uniqueName)
                .containsExactly("[Store].[City].[Jena]", "[Store].[City].[Lyon]");
        assertThat(set.getMembersLookup().getMembers().get(1).getMember()).extracting(Datasets::uniqueName)
                .containsExactly("[Measures].[Revenue]");
    }

    @Test
    void aLookupMemberCarriesNoDisplayInformation() {
        NormTupleSet set = NormalisedAxes.normalised(citiesByRevenue());

        assertThat(set.getMembersLookup().getMembers().get(0).getMember()).allSatisfy(member -> assertThat(
                member.getAny()).extracting(CellProperty::getTagName).doesNotContain("DisplayInfo"));
    }

    @Test
    void eachTupleRefersToItsMembersWithTheirDisplayInformation() {
        NormTupleSet set = NormalisedAxes.normalised(citiesByRevenue());

        assertThat(set.getNormTuples().getNormTuple()).extracting(tuple -> tuple.getMemberRef().stream()
                .map(NormTuplesTypeNormTupleMemberRef::getMemberOrdinal).toList())
                .containsExactly(List.of(0, 0), List.of(0, 0), List.of(1, 0));
        assertThat(set.getNormTuples().getNormTuple().get(1).getMemberRef().get(0).getMemberDispInfo())
                .isEqualTo(0x20000);
    }

    @Test
    void readBackTheyAreTheTuplesWritten() {
        TuplesType tuples = citiesByRevenue();

        TuplesType again = NormalisedAxes.tuplesOf(NormalisedAxes.normalised(tuples));

        assertThat(again.getTuple()).hasSameSizeAs(tuples.getTuple());
        for (int index = 0; index < tuples.getTuple().size(); index++) {
            List<MemberType> written = tuples.getTuple().get(index).getMember();
            List<MemberType> read = again.getTuple().get(index).getMember();
            for (int position = 0; position < written.size(); position++) {
                assertThat(read.get(position).getAny()).extracting(CellProperty::getTagName, CellProperty::getValue)
                        .as("the member at " + index + "/" + position).containsExactlyElementsOf(written.get(position)
                                .getAny().stream().map(p -> Tuple.tuple(p.getTagName(), p.getValue()))
                                .toList());
            }
        }
    }
}
