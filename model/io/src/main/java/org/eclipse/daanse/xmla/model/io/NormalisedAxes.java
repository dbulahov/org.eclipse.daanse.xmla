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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.xmla.model.mddataset.Axis;
import org.eclipse.daanse.xmla.model.mddataset.CellProperty;
import org.eclipse.daanse.xmla.model.mddataset.MdDataset;
import org.eclipse.daanse.xmla.model.mddataset.MdDatasetFactory;
import org.eclipse.daanse.xmla.model.mddataset.MemberType;
import org.eclipse.daanse.xmla.model.mddataset.SetType;
import org.eclipse.daanse.xmla.model.mddataset.TupleType;
import org.eclipse.daanse.xmla.model.mddataset.TuplesType;
import org.eclipse.daanse.xmla.model.msxmla.MsXmlaFactory;
import org.eclipse.daanse.xmla.model.msxmla.NormTupleSet;
import org.eclipse.daanse.xmla.model.msxmla.NormTuplesTypeNormTuple;
import org.eclipse.daanse.xmla.model.msxmla.NormTuplesTypeNormTupleMemberRef;
import org.eclipse.emf.ecore.util.EcoreUtil;

/**
 * The tuples of a normalised axis, [MS-SSAS] 2.2.4.1.1.2.1.1.6, as a Tuples set holds them.
 * <p>
 * A server writes an axis normalised when the client sets bit 0x01 of DbpropMsmdOptimizeResponse: each tuple is a
 * list of references, one per hierarchy, each an ordinal into that position's list of members plus the member's
 * display information. A tuple member carries that information as {@code DisplayInfo} after {@code LNum}; a lookup
 * member does not carry it at all.
 */
public final class NormalisedAxes {

    private static final List<String> HEAD = List.of("UName", "Caption", "LName", "LNum");

    private NormalisedAxes() {
        // static access only
    }

    /** The tuples of a normalised set, each member a copy of the one its reference points at. */
    public static TuplesType tuplesOf(NormTupleSet set) {
        MdDatasetFactory factory = MdDatasetFactory.eINSTANCE;
        TuplesType tuples = factory.createTuplesType();
        if (set.getNormTuples() == null) {
            return tuples;
        }
        for (NormTuplesTypeNormTuple normTuple : set.getNormTuples().getNormTuple()) {
            TupleType tuple = factory.createTupleType();
            List<NormTuplesTypeNormTupleMemberRef> references = normTuple.getMemberRef();
            for (int position = 0; position < references.size(); position++) {
                NormTuplesTypeNormTupleMemberRef reference = references.get(position);
                MemberType member = EcoreUtil.copy(set.getMembersLookup().getMembers().get(position).getMember()
                        .get(reference.getMemberOrdinal()));
                if (reference.getMemberDispInfo() != null) {
                    CellProperty displayInfo = factory.createCellProperty();
                    displayInfo.setTagName("DisplayInfo");
                    displayInfo.setValue(String.valueOf(reference.getMemberDispInfo()));
                    member.getAny().add(afterTheHead(member), displayInfo);
                }
                tuple.getMember().add(member);
            }
            tuples.getTuple().add(tuple);
        }
        return tuples;
    }

    /**
     * The tuples as a normalised set, as a server writes them for bit 0x01: per position of the tuple the members in
     * the order they first appear, without their {@code DisplayInfo}; each tuple the ordinals of its members in
     * those lists, with the member's display information as it stood in that tuple.
     */
    public static NormTupleSet normalised(TuplesType tuples) {
        MsXmlaFactory factory = MsXmlaFactory.eINSTANCE;
        NormTupleSet set = factory.createNormTupleSet();
        set.setNormTuples(factory.createNormTuplesType());
        set.setMembersLookup(factory.createNormTupleSetMembersLookup());
        List<Map<List<String>, Integer>> ordinals = new ArrayList<>();
        for (TupleType tuple : tuples.getTuple()) {
            NormTuplesTypeNormTuple normTuple = factory.createNormTuplesTypeNormTuple();
            List<MemberType> members = tuple.getMember();
            for (int position = 0; position < members.size(); position++) {
                if (ordinals.size() == position) {
                    ordinals.add(new HashMap<>());
                    set.getMembersLookup().getMembers().add(MdDatasetFactory.eINSTANCE.createMembersType());
                }
                MemberType member = members.get(position);
                MemberType looked = EcoreUtil.copy(member);
                CellProperty displayInfo = null;
                for (CellProperty property : List.copyOf(looked.getAny())) {
                    if ("DisplayInfo".equals(property.getTagName())) {
                        displayInfo = property;
                        looked.getAny().remove(property);
                    }
                }
                Map<List<String>, Integer> known = ordinals.get(position);
                List<MemberType> lookup = set.getMembersLookup().getMembers().get(position).getMember();
                Integer ordinal = known.computeIfAbsent(identityOf(looked), key -> {
                    lookup.add(looked);
                    return lookup.size() - 1;
                });
                NormTuplesTypeNormTupleMemberRef reference = factory.createNormTuplesTypeNormTupleMemberRef();
                reference.setMemberOrdinal(ordinal);
                if (displayInfo != null && displayInfo.getValue() != null) {
                    reference.setMemberDispInfo(Integer.valueOf(displayInfo.getValue()));
                }
                normTuple.getMemberRef().add(reference);
            }
            set.getNormTuples().getNormTuple().add(normTuple);
        }
        return set;
    }

    /** What makes two members the same member of a lookup: the hierarchy and the unique name. */
    private static List<String> identityOf(MemberType member) {
        String uniqueName = member.getAny().stream().filter(property -> "UName".equals(property.getTagName()))
                .map(CellProperty::getValue).findFirst().orElse(null);
        if (uniqueName == null) {
            // without a unique name only the member's whole content tells it apart
            StringBuilder content = new StringBuilder();
            member.getAny().forEach(property -> content.append(property.getTagName()).append('=')
                    .append(property.getValue()).append(';'));
            uniqueName = content.toString();
        }
        return Arrays.asList(member.getHierarchy(), uniqueName);
    }

    /** The dataset with every normalised set of its axes replaced by its tuples; the same dataset, changed. */
    public static MdDataset withTuples(MdDataset dataset) {
        if (dataset.getAxes() == null) {
            return dataset;
        }
        for (Axis axis : dataset.getAxes().getAxis()) {
            List<SetType> sets = axis.getSetType();
            for (int index = 0; index < sets.size(); index++) {
                if (sets.get(index) instanceof NormTupleSet normalised) {
                    sets.set(index, tuplesOf(normalised));
                }
            }
        }
        return dataset;
    }

    /** The index after the last of UName, Caption, LName and LNum, or 0 when the member has none of them. */
    private static int afterTheHead(MemberType member) {
        int after = 0;
        List<CellProperty> properties = member.getAny();
        for (int index = 0; index < properties.size(); index++) {
            if (HEAD.contains(properties.get(index).getTagName())) {
                after = index + 1;
            }
        }
        return after;
    }
}
