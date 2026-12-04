/*
 * LazyInitializer.java
 *
 * This source code is subject to terms and conditions of the Apache License, Version 2.0.
 * A copy of the license can be found in the License.html file at the root of this distribution.
 * By using this source code in any fashion, you are agreeing to be bound by the terms of the
 * Apache License, Version 2.0.
 *
 * You must not remove this notice, or any other, from this software.
 */

package com.strobel.core;

import java.util.concurrent.atomic.AtomicReference;

/**
 * A value which is created on first access and safely published to all threads, in the manner of
 * the {@code LazyInitializer} of Apache Commons Lang.
 * <p>
 * {@link #initialize()} is called while holding the lock, and not again once it has returned a
 * value. A {@code null} result, or an exception, leaves the value to be created by a later call.
 *
 * @param <T> the type of the value
 */
public abstract class LazyInitializer<T> {
    private final AtomicReference<T> _value = new AtomicReference<>();
    private final Object _lock;

    /** Creates a value guarded by a lock of its own. */
    protected LazyInitializer() {
        _lock = this;
    }

    /**
     * Creates a value guarded by a shared lock, for an initialization which must be ordered with
     * other work done under that lock.
     *
     * @param lock the object to synchronize on while creating the value
     */
    protected LazyInitializer(final Object lock) {
        _lock = VerifyArgument.notNull(lock, "lock");
    }

    /** Returns the value, creating it first if there is none yet. */
    public final T get() {
        T result = _value.get();

        if (result == null) {
            synchronized (_lock) {
                result = _value.get();

                if (result == null) {
                    result = initialize();
                    _value.set(result);
                }
            }
        }

        return result;
    }

    /** Returns the value if there is one, or {@code null}, without creating it. */
    public final T peek() {
        return _value.get();
    }

    /**
     * Replaces the value.
     *
     * @param value the new value, or {@code null} to have the next {@link #get()} create one
     */
    public final void set(final T value) {
        _value.set(value);
    }

    /** Creates the value. */
    protected abstract T initialize();
}
