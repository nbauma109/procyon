[![](https://jitpack.io/v/nbauma109/procyon.svg)](https://jitpack.io/#nbauma109/procyon)
[![Coverage Status](https://codecov.io/gh/nbauma109/procyon/branch/master/graph/badge.svg)](https://app.codecov.io/gh/nbauma109/procyon)

### Why a fork ?

  * I haven't been able to get my multiple pull requests merged for years ([#52](https://github.com/mstrobel/procyon/pull/52), [#53](https://github.com/mstrobel/procyon/pull/53), [#55](https://github.com/mstrobel/procyon/pull/55), [#59](https://github.com/mstrobel/procyon/pull/59), [#60](https://github.com/mstrobel/procyon/pull/60))
  * Original project hasn't been maintained for years
  * I haven't been able to get in touch by e-mail with Mike Strobel
  * I need this fork for line number realignment to work properly in Eclipse Enhanced Decompiler plugin ([ECD](https://github.com/nbauma109/ecd)) 

![](https://mstrobel.github.io/procyon/procyon.png)

*Procyon* is a suite of Java metaprogramming tools focused on code generation and analysis.  It includes the following libraries:

  1. Core Framework
  2. [Reflection Framework](https://github.com/mstrobel/procyon/wiki/Reflection-Framework)
  3. [Expressions Framework](https://github.com/mstrobel/procyon/wiki/Expressions-Framework)
  4. Compiler Toolset
  5. [Java Decompiler](https://github.com/mstrobel/procyon/wiki/Java-Decompiler)

The Procyon libraries are available from **Maven Central** under group ID `org.bitbucket.mstrobel`.

For the ongoing modern decompiler migration and the legacy engine option, see [Modern engine migration](docs/modern-engine.md).

### Core Framework

The `procyon-core` framework contains common support classes used by the other Procyon APIs.  Its facilities include string manipulation, collection extensions, filesystem/path utilities, freezable objects and collections, attached data stores, and some runtime type helpers.

### Reflection Framework
The `procyon-reflection` framework provides a rich reflection and code generation API with full support for generics, wildcards, and other high-level Java type concepts.  It is based on .NET's `System.Reflection` and `System.Reflection.Emit` APIs and is meant to address many of the shortcomings of the core Java reflection API, which offers rather limited and cumbersome support for generic type inspection.  Its code generation facilities include a `TypeBuilder`, `MethodBuilder`, and a bytecode emitter.

For more information, see the [Reflection Framework](https://github.com/mstrobel/procyon/wiki/Reflection-Framework) topic.

#### Example

```java
final Type<Map> map = Type.of(Map.class);
final Type<?> rawMap = map.getErasedType();
final Type<Map<String, Integer>> boundMap = map.makeGenericType(Types.String, Types.Integer);

System.out.println(map.getDeclaredMethods().get(1));
System.out.println(rawMap.getDeclaredMethods().get(1));
System.out.println(boundMap.getDeclaredMethods().get(1));

System.out.println(boundMap.getGenericTypeParameters());
System.out.println(boundMap.getTypeArguments());
```

#### Output

```text
public abstract V put(K, V)
public abstract Object put(Object, Object)
public abstract Integer put(String, Integer)
[K, V]
[java.lang.String, java.lang.Integer]
```

### Expressions Framework

The `procyon-expressions` framework provides a more natural form of code generation.
Rather than requiring bytecode to be emitted directly, as with `procyon-reflection`
and other popular libraries like ASM, `procyon-expressions` enables code composition
using declarative expression trees.  These expression trees may then be compiled directly
into callbacks or coupled with a `MethodBuilder`.  The `procyon-expressions` API is
almost a direct port of `System.Linq.Expressions` from .NET's Dynamic Language Runtime,
minus the dynamic callsite support (and with more relaxed rules regarding type conversions).

#### Example
```java   
//
// This lambda closes over a complex constant (a String array).
//

final ConstantExpression items = constant(
    new String[] { "one", "two", "three", "four", "five" }
);

//
// If written in Java, the constructed expression would look something like this:
// 
// () -> {
//     for (String item : <closure>items)
//         System.out.printf("Got item: %s\n", item);
// }
//

final ParameterExpression item = variable(Types.String, "item");

final LambdaExpression<Runnable> runnable = lambda(
    Type.of(Runnable.class),
    forEach(
        item,
        items,
        call(
            field(null, Types.System.getField("out")),
            "printf",
            constant("Got item: %s\n"),
            item
        )
    )
);

System.out.println(runnable);

final Runnable delegate = runnable.compile();

delegate.run();
```

#### Output
```text
() => for (String item : [one, two, three, four, five])
    System.out.printf("Got item: %s\n", new Object[] { item })

Got item: one
Got item: two
Got item: three
Got item: four
Got item: five
```

### Compiler Toolset

The `procyon-compilertools` project is a work in progress that includes:

  1. Class metadata and bytecode inspection/manipulation facilities based on `Mono.Cecil`
  2. An optimization and decompiler framework based on `ILSpy`

The Compiler Toolset is still early in development and subject to change.

### Decompiler Front-End

`procyon-decompiler` is a standalone front-end for the Java decompiler included in
`procyon-compilertools`.  All dependencies are embedded in the JAR for easy redistribution.
For more information about the decompiler, see the [Java Decompiler](https://github.com/mstrobel/procyon/wiki/Java-Decompiler) wiki page.

#### Filtering classes

Use `-f` or `--filter` with a Java regular expression to restrict decompilation:

```sh
java -jar procyon-decompiler.jar --filter 'com\.example\.service\..*' -o output application.jar
```

The entire fully qualified binary class name (for example, `com.example.service.UserService`) must match, without the `.class` suffix. The filter also applies to explicit class inputs and the deprecated `-jar` option. Nested classes retain the usual behavior: they may appear within a matching enclosing class. Nonmatching classes remain available for dependency resolution.

## Powered by Procyon

Check out these third party products based on Procyon!  Are you using Procyon in one of your projects?  Contact me ([email](mailto:mike.strobel@gmail.com) / [twitter](https://twitter.com/mstrobel)) if you would like it listed here. 

  - [SecureTeam Java Decompiler](http://www.secureteam.net/Java-Decompiler.aspx)   
    A JavaFX-based decompiler front-end with fast and convenient code navigation.  Download it, or launch it directly from your browser.

  - [Bytecode Viewer](https://github.com/Konloch/bytecode-viewer) is an open source Java decompilation, disassembly, and debugging suite by [@Konloch](https://twitter.com/Konloch).  It can produce decompiled sources from several modern Java decompilers, including Procyon, CFR, and FernFlower.





