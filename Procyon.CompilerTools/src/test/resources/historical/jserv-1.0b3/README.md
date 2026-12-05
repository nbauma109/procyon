# Apache JServ 1.0b3 historical bytecode fixture

The original February 1999 release binaries are stored as
`org/apache/java/lang/Lock.class` and `org/apache/java/lang/TimeoutException.class`
in the test resources. The latter is a type-resolution dependency only.

- Binary distribution: https://archive.apache.org/dist/java/jserv/old/Apache-JServ-1.0b3.jar.gz
- Source distribution: https://archive.apache.org/dist/java/jserv/old/Apache-JServ-1.0b3.tar.gz
- Binary distribution SHA-256: `b833aec73340c81155fa0a06b2317e0979a966146655d81c7e747faa80f08031`

The original sources and their copyright notices and license terms are supplied
in this directory (trailing whitespace normalized). This product includes software developed by the
Java Apache Project for use in the Apache JServ servlet engine project
(http://java.apache.org/).

- Source distribution SHA-256: `13a60922281a779c537169a082011bc2c839337002d0a9efcda648e41fefae3d`

The class-file major version is 45. Lock contains eight jsr instructions and
four ret instructions across its four locking methods. The expected Java
output was checked against the original source: it preserves the synchronized
methods, the distinction between the timed read loop and the timed write
conditional, timeout arithmetic, and all four finally blocks. The differences
are an explicit default constructor, explicit receivers, equivalent standalone
increment and decrement expressions, Boolean negation, local variable names,
and the explicit long literal suffix.

The test accepts two complete golden outputs differing only in the names of
the timeout parameter and deadline local variable, which depend on the Java
runtime. All other source tokens must match.

The fixture is never executed or recompiled.
