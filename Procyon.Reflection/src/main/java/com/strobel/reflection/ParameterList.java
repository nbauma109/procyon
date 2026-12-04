/*
 * ParameterList.java
 *
 * Copyright (c) 2012 Mike Strobel
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.reflection;

import com.strobel.core.LazyInitializer;
import com.strobel.core.ReadOnlyList;
import com.strobel.core.VerifyArgument;

import java.util.List;

/**
 * @author Mike Strobel
 */
public final class ParameterList extends ReadOnlyList<ParameterInfo> {
    private static final String ELEMENTS_ARGUMENT_NAME = "elements";

    private static final ParameterList EMPTY = new ParameterList();

    public static ParameterList empty() {
        return EMPTY;
    }

    private final LazyInitializer<TypeList> _parameterTypes = new LazyInitializer<TypeList>() {
        @Override
        protected TypeList initialize() {
            final Type<?>[] types = new Type<?>[size()];
            for (int i = 0, n = size(); i < n; i++) {
                types[i] = ParameterList.this.get(i).getParameterType();
            }
            return new TypeList(types);
        }
    };

    public TypeList getParameterTypes() {
        return _parameterTypes.get();
    }

    public ParameterList(final List<ParameterInfo> elements) {
        super(ParameterInfo.class, VerifyArgument.noNullElements(elements, ELEMENTS_ARGUMENT_NAME));
    }

    public ParameterList(final ParameterInfo... elements) {
        super(VerifyArgument.noNullElements(elements, ELEMENTS_ARGUMENT_NAME));
    }

    public ParameterList(final ParameterInfo[] elements, final int offset, final int length) {
        super(VerifyArgument.noNullElements(elements, offset, length, ELEMENTS_ARGUMENT_NAME), offset, length);
    }
}
