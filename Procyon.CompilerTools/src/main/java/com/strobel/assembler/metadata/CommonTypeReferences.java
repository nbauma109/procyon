/*
 * CommonTypeReferences.java
 *
 * Copyright (c) 2013 Mike Strobel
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

package com.strobel.assembler.metadata;

import com.strobel.util.ContractUtils;

public final class CommonTypeReferences {
    public static final TypeReference Object;
    public static final TypeReference String;
    public static final TypeReference Serializable;
    public static final TypeReference Class;
    public static final TypeReference Annotation;
    public static final TypeReference Throwable;
    public static final TypeReference AutoCloseable;

    public static final TypeReference StringBuilder;
    public static final TypeReference StringBuffer;

    public static final TypeReference Number;

    public static final TypeReference Void;
    public static final TypeReference Boolean;
    public static final TypeReference Character;
    public static final TypeReference Byte;
    public static final TypeReference Short;
    public static final TypeReference Integer;
    public static final TypeReference Long;
    public static final TypeReference Float;
    public static final TypeReference Double;

    public static final TypeReference IllegalStateException;
    public static final TypeReference ClassNotFoundException;
    public static final TypeReference NoClassDefFoundError;

    public static final TypeReference LambdaMetafactory;
    public static final TypeReference StringConcatFactory;
    public static final TypeReference ObjectMethods;

    static {
        final MetadataParser parser = new MetadataParser(MetadataSystem.instance());

        Object = parser.parseTypeDescriptor("java/lang/Object");
        String = parser.parseTypeDescriptor("java/lang/String");
        Serializable = parser.parseTypeDescriptor("java/lang/Serializable");
        Class = parser.parseTypeDescriptor("java/lang/Class");
        Annotation = parser.parseTypeDescriptor("java/lang/annotation/Annotation");
        Throwable = parser.parseTypeDescriptor("java/lang/Throwable");
        AutoCloseable = parser.parseTypeDescriptor("java/lang/AutoCloseable");

        StringBuilder = parser.parseTypeDescriptor("java/lang/StringBuilder");
        StringBuffer = parser.parseTypeDescriptor("java/lang/StringBuffer");

        Number = parser.parseTypeDescriptor("java/lang/Number");

        Void = parser.parseTypeDescriptor("java/lang/Void");
        Boolean = parser.parseTypeDescriptor("java/lang/Boolean");
        Character = parser.parseTypeDescriptor("java/lang/Character");
        Byte = parser.parseTypeDescriptor("java/lang/Byte");
        Short = parser.parseTypeDescriptor("java/lang/Short");
        Integer = parser.parseTypeDescriptor("java/lang/Integer");
        Long = parser.parseTypeDescriptor("java/lang/Long");
        Float = parser.parseTypeDescriptor("java/lang/Float");
        Double = parser.parseTypeDescriptor("java/lang/Double");

        IllegalStateException = parser.parseTypeDescriptor("java/lang/IllegalStateException");
        ClassNotFoundException = parser.parseTypeDescriptor("java/lang/ClassNotFoundException");
        NoClassDefFoundError = parser.parseTypeDescriptor("java/lang/NoClassDefFoundError");

        LambdaMetafactory = parser.parseTypeDescriptor("java/lang/invoke/LambdaMetafactory");
        StringConcatFactory = parser.parseTypeDescriptor("java/lang/invoke/StringConcatFactory");
        ObjectMethods = parser.parseTypeDescriptor("java/lang/runtime/ObjectMethods");
    }

    private CommonTypeReferences() {
        throw ContractUtils.unreachable();
    }
}
