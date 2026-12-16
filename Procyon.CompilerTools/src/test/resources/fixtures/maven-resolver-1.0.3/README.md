# Maven Resolver 1.0.3 regression fixture

`TrackingFileManager.class` is the unmodified class file extracted from
`org.apache.maven.resolver:maven-resolver-impl:1.0.3` (Apache License 2.0).
It preserves the original compiler's explicit try/catch/finally exception handler
layout after `TrackingFileManager` became an interface in later releases.
The original artifact's LICENSE and NOTICE accompany the bytecode.

To reproduce, download the JAR from Maven Central and run:

```sh
unzip -p maven-resolver-impl-1.0.3.jar org/eclipse/aether/internal/impl/TrackingFileManager.class > TrackingFileManager.class
```

SHA-256 of the JAR: `1e64010d15da5feb2b118bccb5b10d565175cd515884da1d210b702630d234a6`

SHA-256 of the class: `e0f43c2b2abf4d07d19fbadd53f6214a15726c592f15837e7b3aa257f0d58eb5`

The fixture is intentionally stored outside its package path; the test loads it
by file path rather than shadowing the newer interface on the test classpath.
