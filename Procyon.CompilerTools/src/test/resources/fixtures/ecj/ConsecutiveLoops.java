public class ConsecutiveLoops {
    static int[] add(int[] values, int amount) {
        if (amount == 0) {
            return values;
        }
        Object next = null;
        while (amount > 0) {
            long proposed = values[1] + amount;
            if (proposed <= 9) {
                values[1] = (int) proposed;
                break;
            }
            if (next == null) {
                next = "x";
            }
            amount -= 9 + 1 - values[1];
            values[0]++;
            values[1] = 0;
        }
        while (amount < 0) {
            long proposed = values[1] + amount;
            if (proposed >= 0) {
                values[1] = (int) proposed;
                break;
            }
            if (next == null) {
                next = "y";
            }
            amount -= -1 - values[1];
            values[0]--;
            values[1] = 9;
        }
        return set(values, values[1]);
    }
    static int[] set(int[] v, int x) { v[1] = x; return v; }
    public static String run() {
        return java.util.Arrays.toString(add(new int[] { 5, 5 }, 27)) + java.util.Arrays.toString(add(new int[] { 5, 5 }, -27));
    }
}
