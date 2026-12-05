# Bytecode of newer compilers

The tests run on Java 8, which cannot produce the class files of later compilers, so they are checked
in.  They were compiled from the sources next to them with a Java 17 compiler:

```sh
javac --release 11 -d java11 Java11Resources.java
javac --release 17 -d java17 Java17Features.java
javac --release 11 -XDstringConcat=indy -d concat PlainConcat.java
```

The classes under `samples` are the sample programs of the other tests, one folder per program,
compiled with `javac --release 11 -encoding UTF-8`.
`GenericSamples` is compiled with `-g` as well.
