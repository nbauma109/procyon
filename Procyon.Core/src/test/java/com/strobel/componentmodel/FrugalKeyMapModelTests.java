package com.strobel.componentmodel;

import org.junit.Test;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.*;

/** The map changes its representation with its size, but has to behave like any other persistent map. */
public class FrugalKeyMapModelTests {
    private static final int KEY_COUNT = 40;

    @Test
    public void behavesLikeACopiedMapWhileGrowingAndShrinking() {
        final List<Key<String>> keys = new ArrayList<>();

        for (int i = 0; i < KEY_COUNT; i++) {
            keys.add(Key.<String>create("model" + i));
        }

        final Random random = new Random(20261205);
        final List<FrugalKeyMap> versions = new ArrayList<>();
        final List<Map<Key<String>, String>> expected = new ArrayList<>();

        FrugalKeyMap map = FrugalKeyMap.EMPTY;
        Map<Key<String>, String> model = new IdentityHashMap<>();

        for (int step = 0; step < 600; step++) {
            final Key<String> key = keys.get(random.nextInt(keys.size()));

            // The map grows for the first half of the run and shrinks during the second.
            final boolean add = random.nextInt(4) < (step < 300 ? 3 : 1);

            model = new IdentityHashMap<>(model);

            if (add) {
                final String value = "value" + step;

                map = map.plus(key, value);
                model.put(key, value);
            }
            else {
                final FrugalKeyMap before = map;

                map = map.minus(key);

                if (model.remove(key) == null) {
                    assertSame(before, map);
                }
            }

            versions.add(map);
            expected.add(model);
        }

        for (int version = 0; version < versions.size(); version++) {
            assertEquals(expected.get(version).isEmpty(), versions.get(version).isEmpty());

            for (final Key<String> key : keys) {
                assertEquals("version " + version + ", " + key,
                             expected.get(version).get(key),
                             versions.get(version).get(key));
            }
        }
    }
}
