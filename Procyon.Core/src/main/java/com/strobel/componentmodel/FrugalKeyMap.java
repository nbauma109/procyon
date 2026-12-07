/*
 * FrugalKeyMap.java
 *
 * Copyright (c) 2013 Mike Strobel
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.componentmodel;

import com.strobel.annotations.NotNull;
import com.strobel.annotations.Nullable;
import com.strobel.core.VerifyArgument;

import java.util.Arrays;

public interface FrugalKeyMap {
    public static final FrugalKeyMap EMPTY = new EmptyKeyMap();

    @NotNull
    <V> FrugalKeyMap plus(@NotNull final Key<V> key, @NotNull final V value);

    @NotNull
    <V> FrugalKeyMap minus(@NotNull final Key<V> key);

    @Nullable
    <V> V get(@NotNull final Key<V> key);

    @Override
    String toString();

    boolean isEmpty();
}

final class EmptyKeyMap implements FrugalKeyMap {
    @NotNull
    @Override
    public <V> FrugalKeyMap plus(@NotNull final Key<V> key, @NotNull final V value) {
        VerifyArgument.notNull(key, "key");
        VerifyArgument.notNull(value, FrugalKeyMapConstants.VALUE_ARGUMENT_NAME);

        return new SingleKeyMap<>(key.hashCode(), value);
    }

    @NotNull
    @Override
    public final <V> FrugalKeyMap minus(@NotNull final Key<V> key) {
        VerifyArgument.notNull(key, "key");
        return this;
    }

    @Override
    public final <V> V get(@NotNull final Key<V> key) {
        return null;
    }

    @Override
    public final boolean isEmpty() {
        return true;
    }
}

final class SingleKeyMap<V> implements FrugalKeyMap {
    private final int _keyIndex;
    private final V _value;

    SingleKeyMap(final int keyIndex, final V value) {
        _keyIndex = keyIndex;
        _value = value;
    }

    @NotNull
    @Override
    public final <V> FrugalKeyMap plus(@NotNull final Key<V> key, @NotNull final V value) {
        VerifyArgument.notNull(key, "key");
        VerifyArgument.notNull(value, FrugalKeyMapConstants.VALUE_ARGUMENT_NAME);

        if (key.hashCode() == _keyIndex) {
            return new SingleKeyMap<>(key.hashCode(), value);
        }

        return new PairKeyMap(_keyIndex, _value, key.hashCode(), value);
    }

    @NotNull
    @Override
    public final <V> FrugalKeyMap minus(@NotNull final Key<V> key) {
        VerifyArgument.notNull(key, "key");

        if (key.hashCode() == _keyIndex) {
            return EMPTY;
        }

        return this;
    }

    @Override
    @SuppressWarnings("unchecked")
    public final <V> V get(@NotNull final Key<V> key) {
        VerifyArgument.notNull(key, "key");

        if (key.hashCode() == _keyIndex) {
            return (V)_value;
        }

        return null;
    }

    @Override
    public final boolean isEmpty() {
        return false;
    }
}

final class PairKeyMap implements FrugalKeyMap {
    private final int _keyIndex1;
    private final int _keyIndex2;
    private final Object _value1;
    private final Object _value2;

    PairKeyMap(
        final int keyIndex1,
        final Object value1,
        final int keyIndex2,
        final Object value2) {

        _keyIndex1 = keyIndex1;
        _keyIndex2 = keyIndex2;
        _value1 = VerifyArgument.notNull(value1, "value1");
        _value2 = VerifyArgument.notNull(value2, "value2");
    }

    @NotNull
    @Override
    public final <V> FrugalKeyMap plus(@NotNull final Key<V> key, @NotNull final V value) {
        VerifyArgument.notNull(key, "key");
        VerifyArgument.notNull(value, FrugalKeyMapConstants.VALUE_ARGUMENT_NAME);

        final int keyIndex = key.hashCode();

        if (keyIndex == _keyIndex1) {
            return new PairKeyMap(keyIndex, value, _keyIndex2, _value2);
        }

        if (keyIndex == _keyIndex2) {
            return new PairKeyMap(keyIndex, value, _keyIndex1, _value1);
        }

        return new ArrayKeyMap(
            new int[] { _keyIndex1, _keyIndex2, keyIndex },
            new Object[] { _value1, _value2, value }
        );
    }

    @NotNull
    @Override
    public final <V> FrugalKeyMap minus(@NotNull final Key<V> key) {
        VerifyArgument.notNull(key, "key");

        final int keyIndex = key.hashCode();

        if (keyIndex == _keyIndex1) {
            return new SingleKeyMap<>(_keyIndex2, _value2);
        }

        if (keyIndex == _keyIndex2) {
            return new SingleKeyMap<>(_keyIndex1, _value1);
        }

        return this;
    }

    @Override
    @SuppressWarnings("unchecked")
    public final <V> V get(@NotNull final Key<V> key) {
        VerifyArgument.notNull(key, "key");

        if (key.hashCode() == _keyIndex1) {
            return (V)_value1;
        }

        if (key.hashCode() == _keyIndex2) {
            return (V)_value2;
        }

        return null;
    }

    @Override
    public final boolean isEmpty() {
        return false;
    }
}

final class ArrayKeyMap implements FrugalKeyMap {
    private final int[] _keyIndexes;
    private final Object[] _values;

    ArrayKeyMap(final int[] keyIndexes, final Object[] values) {
        _keyIndexes = keyIndexes;
        _values = values;
    }

    @NotNull
    @Override
    public final <V> FrugalKeyMap plus(@NotNull final Key<V> key, @NotNull final V value) {
        VerifyArgument.notNull(key, "key");
        VerifyArgument.notNull(value, FrugalKeyMapConstants.VALUE_ARGUMENT_NAME);

        final Object[] newValues;
        final int keyIndex = key.hashCode();
        final int[] oldKeys = _keyIndexes;
        final int oldLength = oldKeys.length;

        for (int i = 0; i < oldLength; i++) {
            final int oldKey = oldKeys[i];

            if (oldKey == keyIndex) {
                final Object oldValue = _values[i];

                if (oldValue == value) {
                    return this;
                }

                newValues = Arrays.copyOf(_values, oldLength);
                newValues[i] = value;

                return new ArrayKeyMap(oldKeys, newValues);
            }
        }

        final int[] newKeys = Arrays.copyOf(oldKeys, oldLength + 1);

        newValues = Arrays.copyOf(_values, oldLength + 1);
        newValues[oldLength] = value;
        newKeys[oldLength] = keyIndex;

        return new ArrayKeyMap(newKeys, newValues);
    }

    @NotNull
    @Override
    public final <V> FrugalKeyMap minus(@NotNull final Key<V> key) {
        VerifyArgument.notNull(key, "key");

        final int keyIndex = key.hashCode();
        final int[] oldKeys = _keyIndexes;
        final int oldLength = oldKeys.length;

        for (int i = 0; i < oldLength; i++) {
            final int oldKey = oldKeys[i];

            if (keyIndex == oldKey) {
                final int newLength = oldLength - 1;
                final Object[] oldValues = _values;

                if (newLength == 2) {
                    switch (i) {
                        case 0:
                            return new PairKeyMap(oldKeys[1], oldValues[1], oldKeys[2], oldValues[2]);
                        case 1:
                            return new PairKeyMap(oldKeys[0], oldValues[0], oldKeys[2], oldValues[2]);
                        default:
                            return new PairKeyMap(oldKeys[0], oldValues[0], oldKeys[1], oldValues[1]);
                    }
                }

                final int[] newKeys = new int[newLength];
                final Object[] newValues = new Object[newLength];

                System.arraycopy(oldKeys, 0, newKeys, 0, i);
                System.arraycopy(oldKeys, i + 1, newKeys, i, oldLength - i - 1);
                System.arraycopy(oldValues, 0, newValues, 0, i);
                System.arraycopy(oldValues, i + 1, newValues, i, oldLength - i - 1);

                return new ArrayKeyMap(newKeys, newValues);
            }
        }

        return this;
    }

    @Override
    @SuppressWarnings("unchecked")
    public final <V> V get(@NotNull final Key<V> key) {
        VerifyArgument.notNull(key, "key");

        final int keyIndex = key.hashCode();

        for (int i = 0; i < _keyIndexes.length; i++) {
            if (_keyIndexes[i] == keyIndex) {
                return (V)_values[i];
            }
        }

        return null;
    }

    @Override
    public final boolean isEmpty() {
        return false;
    }
}

final class FrugalKeyMapConstants {
    static final String VALUE_ARGUMENT_NAME = "value";

    private FrugalKeyMapConstants() {
        throw new AssertionError();
    }
}
