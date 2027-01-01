// Adapted from ICSharpCode.Decompiler/IL/StackType.cs, ILSpy 450002b1bfea38399c278dfdef2739b0a38895f9.
// Copyright (c) 2014 Daniel Grunwald
// Modifications: Copyright (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
//
// Part of Procyon's second decompiler engine, successor to its 2013 legacy engine.
// Java/JVM adaptation of ILSpy / ICSharpCode.Decompiler 11.3.0.10366.
// Upstream baseline: icsharpcode/ILSpy master 450002b1bfea38399c278dfdef2739b0a38895f9 (2026-12-31).
// ASM replaces the legacy Mono.Cecil-derived metadata reader in the second engine.
//
// Permission is hereby granted, free of charge, to any person obtaining a copy of this
// software and associated documentation files (the "Software"), to deal in the Software
// without restriction, including without limitation the rights to use, copy, modify, merge,
// publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons
// to whom the Software is furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all copies or
// substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED,
// INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR
// PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE
// FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT,
// OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER
// DEALINGS IN THE SOFTWARE.
package com.strobel.decompiler.modern;

import org.objectweb.asm.Type;

/** JVM stack categories. CLR native integers, value types and managed pointers do not exist here.
 *  Unlike ILSpy, ordinal-based merging is not valid for JVM verification types.
 */
enum StackType {
    UNKNOWN, I4, I8, F4, F8, OBJ, VOID;

    static StackType of(final Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN: case Type.BYTE: case Type.CHAR: case Type.SHORT: case Type.INT: return I4;
            case Type.LONG: return I8;
            case Type.FLOAT: return F4;
            case Type.DOUBLE: return F8;
            case Type.ARRAY: case Type.OBJECT: return OBJ;
            case Type.VOID: return VOID;
            default: return UNKNOWN;
        }
    }
}
