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

    @SuppressWarnings("java:S3077") // Volatile only publishes the value, which is complete when assigned.
    private volatile TypeList _parameterTypes;

    public TypeList getParameterTypes() {
        TypeList result = _parameterTypes;

        if (result == null) {
            synchronized (this) {
                result = _parameterTypes;

                if (result == null) {
                    final Type<?>[] types = new Type<?>[size()];
                    for (int i = 0, n = size(); i < n; i++) {
                        types[i] = get(i).getParameterType();
                    }
                    _parameterTypes = result = new TypeList(types);
                }
            }
        }

        return result;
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
