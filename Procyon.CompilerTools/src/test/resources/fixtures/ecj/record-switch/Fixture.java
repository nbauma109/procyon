public class Fixture {
    sealed interface Shape permits Circle, Square {}
    record Circle(int radius) implements Shape {}
    record Square(int side) implements Shape {
        public int side() {
            if (side < 0) throw new IllegalStateException("side");
            return side;
        }
    }

    static String describe(Shape shape) {
        return switch (shape) {
            case Circle c when c.radius() > 1 -> "big circle";
            case Circle c -> "circle";
            case Square(int side) -> "square " + side;
        };
    }

    public static String run() {
        String out = describe(new Circle(2)) + ":" + describe(new Circle(1)) + ":" + describe(new Square(3));
        try { describe(null); } catch (NullPointerException e) { out += ":npe"; }
        try { describe(new Square(-1)); } catch (MatchException e) {
            out += ":" + e.getCause().getClass().getSimpleName() + ":" + e.getCause().getMessage();
        }
        return out;
    }
}
