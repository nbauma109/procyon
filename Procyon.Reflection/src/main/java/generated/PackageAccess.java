package generated;

import java.lang.invoke.MethodHandles;

public final class PackageAccess {
    public static MethodHandles.Lookup defaultPackage() {
        return LazyInit.LOOKUP;
    }

    private static final class LazyInit {
        static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();
    }
}
