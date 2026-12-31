// Compiled with ECJ 3.47.0 --release 8 -g.
public class StringSwitchFallThrough {
    static String fallingThrough(String s) {
        String out = "";
        switch (s) {
            case "one": out += "1";
            case "two": out += "2"; break;
            case "three":
            case "four": out += "34"; break;
        }
        return out + ".";
    }

    public static String run() {
        return fallingThrough("one") + fallingThrough("two") +
               fallingThrough("three") + fallingThrough("four") +
               fallingThrough("five") + fallingThrough("ooF"); // same hash as "one"
    }
}
