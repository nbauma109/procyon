/*
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 */

package com.strobel.assembler.ir.attributes;

import com.strobel.assembler.metadata.annotations.TypeAnnotation;

import java.util.List;

import static com.strobel.core.ArrayUtilities.asUnmodifiableList;

public final class TypeAnnotationsAttribute extends SourceAttribute {
    private final byte[] _data;
    private final List<TypeAnnotation> _annotations;

    public TypeAnnotationsAttribute(final String name, final byte[] data, final TypeAnnotation[] annotations) {
        super(name, data.length);
        _data = data;
        _annotations = asUnmodifiableList(annotations);
    }

    /** The content of the attribute as the class file stores it. */
    public byte[] getData() {
        return _data;
    }

    public List<TypeAnnotation> getAnnotations() {
        return _annotations;
    }
}
