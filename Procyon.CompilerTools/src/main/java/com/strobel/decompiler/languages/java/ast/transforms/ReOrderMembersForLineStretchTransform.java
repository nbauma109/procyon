/*
 * ReOrderMembersForLineStretchTransform.java
 *
 * Copyright (c) 2013-2022 Mike Strobel and other contributors
 *
 * This source code is based on Mono.Cecil from Jb Evain, Copyright (c) Jb Evain;
 * and ILSpy/ICSharpCode from SharpDevelop, Copyright (c) AlphaSierraPapa.
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.decompiler.languages.java.ast.transforms;

import com.strobel.decompiler.DecompilerContext;
import com.strobel.decompiler.languages.java.ast.AstNodeCollection;
import com.strobel.decompiler.languages.java.ast.ContextTrackingVisitor;
import com.strobel.decompiler.languages.java.ast.EntityDeclaration;
import com.strobel.decompiler.languages.java.ast.EnumValueDeclaration;
import com.strobel.decompiler.languages.java.ast.FieldDeclaration;
import com.strobel.decompiler.languages.java.ast.MethodDeclaration;
import com.strobel.decompiler.languages.java.ast.Roles;
import com.strobel.decompiler.languages.java.ast.TypeDeclaration;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public class ReOrderMembersForLineStretchTransform extends ContextTrackingVisitor<Void> {

    public ReOrderMembersForLineStretchTransform(DecompilerContext context) {
        super(context);
    }

    @Override
    protected Void visitTypeDeclarationOverride(TypeDeclaration typeDeclaration, Void p) {
        final boolean stretch = context.getSettings().getStretchLines();

        if (stretch) {
            // The position of a nested type depends on the order of its own members.
            super.visitTypeDeclarationOverride(typeDeclaration, p);
        }

        AstNodeCollection<EntityDeclaration> members = typeDeclaration.getChildrenByRole(Roles.TYPE_MEMBER);
        List<EntityDeclaration> sortedMembers = new ArrayList<>(members);
        Collections.sort(sortedMembers, new MemberComparator(stretch ? positions(sortedMembers)
                                                                     : knownLines(sortedMembers)));
        for (EntityDeclaration member : sortedMembers) {
            member.remove();
        }
        for (EntityDeclaration member : sortedMembers) {
            typeDeclaration.addChild(member, Roles.TYPE_MEMBER);
        }
        return p;
    }

    private static Map<EntityDeclaration, Integer> knownLines(final List<EntityDeclaration> members) {
        final Map<EntityDeclaration, Integer> result = new IdentityHashMap<>();

        for (final EntityDeclaration member : members) {
            result.put(member, member.getFirstKnownLineNumber());
        }

        return result;
    }

    /**
     * Estimates the original line of each member.  Fields without a line number stay at the top, as
     * moving them down could turn references to them into illegal forward references.  A method
     * without code, such as an abstract one, stays next to its neighbour in the class file, and
     * anything else of unknown position goes to the end, where it does not push other members off
     * their lines.
     */
    private static Map<EntityDeclaration, Integer> positions(final List<EntityDeclaration> members) {
        final Map<EntityDeclaration, Integer> result = new IdentityHashMap<>();
        final List<EntityDeclaration> pending = new ArrayList<>();
        int previous = 0;

        for (final EntityDeclaration member : members) {
            final int line = firstLine(member);

            if (member instanceof EnumValueDeclaration) {
                // Enum constants have to come first.
                result.put(member, Integer.MIN_VALUE);
            }
            else if (member instanceof FieldDeclaration) {
                result.put(member, Math.max(line, 0));
            }
            else if (line > 0) {
                for (final EntityDeclaration method : pending) {
                    result.put(method, line);
                }

                pending.clear();
                result.put(member, line);

                if (member instanceof MethodDeclaration) {
                    previous = line;
                }
            }
            else if (member instanceof MethodDeclaration) {
                placeWithoutCode(member, previous, result, pending);
            }
            else {
                result.put(member, Integer.MAX_VALUE);
            }
        }

        for (final EntityDeclaration method : pending) {
            result.put(method, Integer.MAX_VALUE);
        }

        return result;
    }

    private static void placeWithoutCode(
        final EntityDeclaration method,
        final int previous,
        final Map<EntityDeclaration, Integer> positions,
        final List<EntityDeclaration> pending) {

        if (previous > 0) {
            positions.put(method, previous);
        }
        else {
            pending.add(method);
        }
    }

    private static int firstLine(final EntityDeclaration member) {
        if (!(member instanceof TypeDeclaration)) {
            return member.getFirstKnownLineNumber();
        }

        int result = 0;

        for (final EntityDeclaration nested : ((TypeDeclaration) member).getMembers()) {
            final int line = firstLine(nested);

            if (line > 0 && (result == 0 || line < result)) {
                result = line;
            }
        }

        return result;
    }

    private static class MemberComparator implements Comparator<EntityDeclaration>, Serializable {

        private static final long serialVersionUID = 1L;

        private final transient Map<EntityDeclaration, Integer> positions;

        MemberComparator(final Map<EntityDeclaration, Integer> positions) {
            this.positions = positions;
        }

        @Override
        public int compare(EntityDeclaration e1, EntityDeclaration e2) {
            return Integer.compare(positions.get(e1), positions.get(e2));
        }
    }
}
