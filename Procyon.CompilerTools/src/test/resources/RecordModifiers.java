// Compiled with: javac --release 17 RecordModifiers.java
public record RecordModifiers(int a) {
    public record Visible(int b) {}
    protected record Inherited(int c) {}
    private record Hidden(int d) {}
    record Local(int e) {}
}
