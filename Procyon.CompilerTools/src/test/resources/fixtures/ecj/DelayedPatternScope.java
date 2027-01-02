// (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
// Compiled with ECJ 3.47.0 -16 -g.
public class DelayedPatternScope {
    static int classify(Object value) {
        if (!(value instanceof Number n)) {
            return -1;
        }
        return n.intValue();
    }

    public static int run() {
        return classify("none") * 100 + classify(7) * 10 + classify(3.5);
    }
}
