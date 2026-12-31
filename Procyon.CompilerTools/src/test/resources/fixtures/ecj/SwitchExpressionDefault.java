// Compiled with ECJ 3.47.0 --release 14 -g.
public class SwitchExpressionDefault {
    static String ofString(String s) {
        return "<" + switch (s) {
            case "a", "b" -> "ab";
            case "c" -> { String t = s + s; yield t; }
            default -> throw new IllegalArgumentException(s);
        } + ">";
    }
    public static String run() {
        String result = ofString("a") + ofString("c");
        try { return result + ofString("d"); }
        catch (IllegalArgumentException e) { return result + ":" + e.getMessage(); }
    }
}
