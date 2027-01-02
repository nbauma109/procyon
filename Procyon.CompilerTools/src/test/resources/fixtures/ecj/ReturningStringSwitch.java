// Compiled with ECJ 3.47.0 --release 8 -g.
public class ReturningStringSwitch {
    static int rank(String s) {
        switch (s) {
            case "one": return 1;
            case "two": return 2;
            default: return 3;
        }
    }

    public static int run() {
        return rank("one") * 1000 + rank("two") * 100 + rank("three") * 10 + rank("ooF");
    }
}
