# Bytecode of newer compilers

The tests run on Java 8, which cannot produce the class files of later compilers, so they are checked
in.  They were compiled with a Java 17 compiler from the sources next to them, which are kept with a
`.txt` suffix so that they are not compiled with the project.  Copy each one to a file named after its
class first:

```sh
cd java11 && cp Java11Resources.java.txt Java11Resources.java \
  && javac --release 11 -d . Java11Resources.java && rm Java11Resources.java && cd ..
cd java17 && cp Java17Features.java.txt Java17Features.java \
  && javac --release 17 -d . Java17Features.java && rm Java17Features.java && cd ..
(cd concat && for name in PlainConcat CharConcat; do cp $name.java.txt $name.java \
  && javac --release 11 -XDstringConcat=indy -d . $name.java && rm $name.java || exit 1; done)
```

The classes under `samples` are the sample programs of the other tests, one folder per program,
compiled with `javac --release 11 -encoding UTF-8`.
`GenericSamples` is compiled with `-g` as well.
