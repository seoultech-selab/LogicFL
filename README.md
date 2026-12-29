# LogicFL

This repository provides the core LogicFL implementation on Java.  

### Steps to Run

* You need to create ``config.properties`` file for configuration first. Please refer to a [sample](analyzer/src/test/resources/config.properties).
* ``target.prefix`` is the prefix of the packages to analyze. If a project has several top-level packages, separate them with commas (e.g., ``target.prefix=app,util``).
* To collect necessary information LogicFL should be executed in the following order.
  - ``CoverageAnalyzer``: it will obtain coverage information.
  - ``StaticAnalyzer``: it will collect facts from covered lines.
  - ``DynamicAnalyzer``: it will collect facts during test execution.
  - ``FaultLocalizer``: lastly it provides the fault localization results.

#### Fault Kinds

LogicFL analyzes Null Pointer Exceptions by default (``fault.kind=npe``, rules in ``npe-rules.pl``).
To analyze index-related exceptions (``IndexOutOfBoundsException``, ``ArrayIndexOutOfBoundsException``, ``StringIndexOutOfBoundsException``, ``NegativeArraySizeException``), set the followings in ``config.properties``.

```
fault.kind=oob
rules.pl=src/main/resources/oob-rules.pl
```

With ``fault.kind=oob``, ``DynamicAnalyzer`` can be skipped. The rules use facts from source code and stack traces; its values make them more precise.
Examples can be found in ``analyzer/src/test/java/sample/oob`` and ``analyzer/src/test/resources/oob``.

When only a recorded failure is available (e.g., ``trigger_tests/<bug.id>`` of Defects4J), tests need not be executed at all.
``FailureTraceImporter`` converts the stack trace text into ``npe.traces.json`` and ``coverage.json`` (classes in the trace, no line coverage).
Then, run ``StaticAnalyzer`` and ``FaultLocalizer`` with the following options. Compiling the project is not required.

```
covered.only=false
inject.probes=false
```

```
java -cp analyzer-0.7.0-all-in-one.jar logicfl.coverage.FailureTraceImporter config.properties trace.txt
java -cp analyzer-0.7.0-all-in-one.jar logicfl.analyzer.StaticAnalyzer config.properties
java -Djava.library.path=/usr/lib/swi-prolog/lib/x86_64-linux -cp analyzer-0.7.0-all-in-one.jar logicfl.analyzer.FaultLocalizer config.properties
```

``StaticAnalyzer`` also exports intra-procedural dependence facts (``control_dep/3``, ``def_use/3``; see ``fact-specification.md``), which can be turned off by ``dependence.facts=false``.

#### Observed Values

``DynamicAnalyzer`` records the values of expressions as ``null_val/2``, ``bool_val/3``, ``int_val/3``, ``length_val/3`` and ``type_val/3`` (see ``fact-specification.md``) for all fault kinds. It requires ``inject.probes=true`` (default).

```
monitor.point=exception
```

* ``monitor.point=exception`` (default): values are read once, when the analyzed exception is thrown.
* ``monitor.point=line``: values are read whenever a line on the stack trace (``monitor.target=trace``) or a covered line (``monitor.target=coverage``) is reached. It is necessary for failures without an exception in the code base, such as assertion failures, and it can be slow for lines executed many times.

The values are stored in ``dynamic-facts.pl``, apart from the static facts. ``FaultLocalizer`` uses them if the file exists; ``use.dynamic.facts=false`` localizes a fault with the static facts only (source code and stack traces), to compare both settings on the same static facts.

Without observed values, ``npe-rules.pl`` starts from the expressions of the failing line which can be null.

#### Requirements

To execute LogicFL, the followings are necessary.

* Java 17 or above.
* [SWI-Prolog](https://www.swi-prolog.org/) installed with [JPL](https://jpl7.org/). 
    - ``FaultLocalizer`` requires both of them installed properly.
    - We recommend to install SWI-Prolog with PPA on Linux machine (check [here](https://www.swi-prolog.org/build/PPA.html)).
        - If it is properly installed, you can find ``libjpl.so`` file under ``/usr/lib/swi-prolog/lib/x86_64-linux``.

### License

LogicFL is released under the [MIT License](LICENSE). It also applies to the version tagged ``ist-submission``, which was used in the paper "Logical Fault Localization for Runtime Exceptions".

The libraries used by LogicFL have their own licenses. ``analyzer/src/test/resources/jacocoagent.jar`` is the JaCoCo agent ([EPL-2.0](https://www.eclipse.org/legal/epl-2.0/)).
