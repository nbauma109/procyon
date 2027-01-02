// (C) 2027 Nicolas Baumann (@nbauma109) assisted by GPT 6.2 Sol
// Compiled with ECJ 3.47.0 -8 -g.
public class VoidFieldAccessors {
    private static int shared;
    private int outer;

    class Member {
        private int own;

        class Deeper {
            int update() {
                outer++;
                shared += 2;
                return own++;
            }
        }
    }

    public static String run() {
        shared = 0;
        VoidFieldAccessors outer = new VoidFieldAccessors();
        Member member = outer.new Member();
        Member.Deeper deeper = member.new Deeper();
        int a = deeper.update();
        int b = deeper.update();
        return a + ":" + b + ":" + outer.outer + ":" + shared + ":" + member.own;
    }
}
