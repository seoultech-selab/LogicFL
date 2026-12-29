## LogicFL's Rules Specifications

LogicFL leverages several sets of rules defined to represent different knowledge related to identify causes of an exception: Null Pointer Exceptions (NPE), index-related exceptions, precondition exceptions and type exceptions. These rules are defined based on facts collected from source code and test execution. (i.e., work with facts defined in fact specification.)

The rules are in six files. A fault kind (``fault.kind`` in ``config.properties``) uses the file with its name, which includes the shared files.

* ``common-rules.pl``: rules shared by all fault kinds - stack traces (``candidate_line/1``, ``trace_called_method/3``), assignments reaching a line (``reaching_def/3``), code facts and utilities.
* ``backtrack-rules.pl``: backtracking from a failure point and ranking of candidates, shared by the index, precondition and type exceptions. It includes ``common-rules.pl``.
* ``npe-rules.pl``: rules for Null Pointer Exceptions. It includes ``common-rules.pl``.
* ``oob-rules.pl``, ``precond-rules.pl``, ``cast-rules.pl``: rules for index-related, precondition and type exceptions. They include ``backtrack-rules.pl``.

This document describes the main rules. The comments in the rule files describe every rule.

Each Knowledge Base (KB) should be constructed for each bug. Mixing facts from different bugs may lead to unexpected results. 

## Rules for Null Pointer Exceptions (``npe-rules.pl``)

### Starting Point

#### find_npe_cause(Expr, Line, Cause, Loc).

*Parameters*
* ``Expr``: an expression which is null and causes an NPE.
* ``Line``: a code line where an NPE is thrown.
* ``Cause``: an identified cause (code fragment) which makes ``Expr`` null to throw an NPE.
* ``Loc``: a code line where the ``Cause`` exists.

*Rule definition*
```
find_npe_cause(Expr, Line, Cause, Loc) :- 
    abolish_all_tables,
    findall((Expr, Line, Cause, Loc), npe_cause(Expr, Line, Cause, Loc), TotalCauses),
    remove_duplicates(TotalCauses, UniqueCauses),
    rank_causes(UniqueCauses, RankedCauses),
    (member((Expr, Line, Cause, Loc), RankedCauses)
    ; findall((X, L), member((_, _, X, L), RankedCauses), Shown), added_path_cond(Shown, Cause, Loc), Expr = Cause, Line = Loc).
```

This predicate is used for the main query. It will identify the causes for all possible ``Expr`` and ``Line`` pairs (``npe(Expr, Line)``, or ``suspicious_expr(Expr, Line)`` without observed values) with ``npe_cause/4``. If you want to identify causes for a specific NPE, caused by a certain expression or thrown at a certain line, you can set ``Expr`` and ``Line`` repsectively.

It removes duplicates for a tuple (``Expr``, ``Line``, ``Cause``, ``Loc``) using ``remove_duplicates/2``, and rank identified candidates with ``rank_causes/2``, then provides each candidate one-by-one with ``member/2``. After them, it provides the conditions on the path to the failure (``added_path_cond/3``, see below), for which ``Expr`` and ``Line`` are the condition itself.

#### npe_start(Start).

What identifies the null expression, the first one available of the followings.

* ``observed``: a null value observed by ``DynamicAnalyzer`` (``null_val/2``, ``npe(Expr, Line)``).
* ``line``: the arguments of the call at the failing line, if the exception was raised in the called method; otherwise the expressions dereferenced at the line. Only expressions which can be null are considered.

#### cause_of(npe(Expr, Line), Cause, Loc), null_step((Expr, Line), (Source, Loc)).

The null value is followed in the same way from every start: ``Expr`` itself, then the expressions the value can come from, from the nearest one to the farthest one (the number of ``null_step/2``).
``null_step/2`` is a step to an assignment reaching the line (``reaching_line/2``, ``reaching_def/3``), an argument of a caller (on the stack trace, if the method is on it), or a returned value.
``can_be_null/1`` excludes expressions which are not null in the code (literals, object creations, primitive types), and with observed values, expressions observed with another value are excluded.

### Rules to Identify Null Expressions

#### npe(Expr, Line).

*Parameters*
* ``Expr``: an expression which is null and causes the NPE.
* ``Line``: a code line where an NPE is thrown.

*Rule definition*
```
npe(Expr, Line) :- 
    candidate_line(Line), 
    find_null_expr(Expr, Line).
```

This predicate is used to find a candidate expression ``Expr`` which is responsible for an NPE thrown at line ``Line``.
It first finds candidate lines from stact traces using ``candidate_line/1``.
Then it searches for null expressions using ``find_null_expr/2``, which are null at the identified candidate lines.

#### candidate_line(Line).

*Parameters*
* ``Line``: a candidate code line appeared in stack traces.

*Rule definition*
```
candidate_line(Line) :- 
    test_failure(Failure, _, _),
    first_target_trace(_, Line, Failure).
```

``candidate_line/1`` identifies candidate lines which may appeared in stack traces when an NPE is thrown.
If there are multiple test failures, it will provide a candidate line for each test failure.
``test_failure/3`` is a semantic fact representing test execution information.

#### first_target_trace(-Trace, -Line, +Failure).

*Parameters*
* ``Trace``: the id of the first target trace. (return)
* ``Line``: a candidate code line appeared in stack traces. (return)
* ``Failure``: a failure id representing an NPE.

*Rule definition*
```
first_target_trace(Trace, Line, Failure) :- 
    target_trace(Trace, Failure, Line, Failure), 
    \+throw_at_line(Line).
first_target_trace(Trace, Line, Failure) :- 
    target_trace(Trace, Next, Line, Failure),
    Next \== Failure,
    (is_non_target(Next) ; 
    	trace_line(Next, NextLine, Failure),
    	throw_at_line(NextLine)), !.
throw_at_line(line(ClassId, LineNum)) :- 
    stmt(_, throw_statement, _, _, range(ClassId, _, _, LineNum, _)).        
```

``first_target_trace/3`` returns the id of the first target trace ``Trace`` and its code line ``Line``, for a given test failure ``Failure``.
A target trace indicates that the code line in the trace can be accessed by the current code base.
This information is given as a fact of ``trace/6``.
``target_trace/4`` is a helper predicate to retrieve only target traces.
Note that if an exception is thrown directly by a ``throw_statement``, this code line is ignored and the trace representing the caller is selected as the first trace (``throw_at_line/1``).


#### find_null_expr(Expr, Line).

*Parameters*
* ``Expr``: an expression which is null and causes the NPE.
* ``Line``: a code line where an NPE is thrown.

*Rule definition*
```
find_null_expr(Expr, Line) :- 
    findall((Expr, Line), null_arg_passed(Expr, Line) ; null_ref(Expr, Line), Candidates),
    remove_duplicates(Candidates, NullExprs),
    member((Expr, Line), NullExprs).
```

``find_null_expr/2`` finds all null expressions which are null at the identified candidate lines.
It first lists up all null expressions identified by ``null_arg_passed/2`` and ``null_ref/2``.
Then it removes duplicates and provides candidate expressions one-by-one.


#### null_arg_passed(Expr, Line).

*Parameters*
* ``Expr``: an expression which is null and causes the NPE.
* ``Line``: a code line where an NPE is thrown.

*Rule definition*
```
null_arg_passed(Expr, Line) :-
    trace_called_method(_, M, Line),
    find_null_arg(Expr, Line, _, M).
trace_called_method(Trace, Method, Line) :-
    trace(Trace, Callee, _, Line, Failure, _),
    (trace(Callee, _, Method, _, Failure, target) ;
        (trace(Callee, _, MethodName, _, Failure, non_target),
        called_method(Method, MethodName, Line))).
find_null_arg(Expr, Line, MI, M) :-
    findall((Expr, Line, MI, M), null_arg(Expr, Line, MI, M), NullArgs),
    remove_duplicates(NullArgs, Unique),
    member((Expr, Line, MI, M), Unique).
null_arg(Expr, Line, MI, M) :-
    null_val(Expr, Line),
    argument(Expr, _, MI),
    method_invoc(MI, M, Line).    
```

``null_arg_passed/2`` identifies a null argument ``Expr`` passed at ``Line``.
It first finds a method ``M`` called at ``Line`` using ``trace_called_method/3``.
Note that ``M`` should be appeared in stack traces, to ensure that this is dynamically called and relevant to an NPE.
Consider a code line ``method1(method2(arg1, arg2), method3(arg3))``. 
If ``method2`` is the one throws an NPE, then it will be identified as ``M`` by ``trace_called_method/3``.
Then the next step is find a null argument of ``M``. 
In the example, ``arg1`` and ``arg2`` can be candidates, and ``find_null_arg/4`` finds all arguments which are null, by applying ``null_arg/4``.


#### null_ref(Expr, Line).

*Parameters*
* ``Expr``: an expression which is null and causes the NPE.
* ``Line``: a code line where an NPE is thrown.

*Rule definition*
```
null_ref(Expr, Line) :- 
    ref(Expr, _, Line), null_val(Expr, Line).
```

``null_ref/2`` identifies a null expression ``Expr`` which is referenced at ``Line``.
Referenced expressions can be found with facts ``ref/3``.
Then for each referenced expression, the fact ``null_val/2`` shows whether ``Expr`` was null at ``Line``.

### Rules to Identify Candidates of NPE Causes

#### cause_of(npe(Expr, Line), Cause, Loc).

*Parameters*
* ``Expr``: an expression which is null and causes an NPE.
* ``Line``: a code line where an NPE is thrown.
* ``Cause``: an identified cause (code fragment) which makes ``Expr`` null to throw an NPE.
* ``Loc``: a code line where the ``Cause`` exists.

*Rule definition*
```
cause_of(npe(Expr, Line), Cause, Loc) :- null_sources([(Expr, Line)], Sources), member((Cause, Loc), Sources).

%The start and all sources of its null value in the order of the number of steps.
null_sources(Start, Sources) :- null_bfs(Start, Start, Sources).
null_bfs([], Seen, Seen).
null_bfs([S|Queue], Seen, Sources) :-
    findall(N, (null_step(S, N), \+ memberchk(N, Seen)), Ns0), remove_duplicates(Ns0, Ns),
    append(Seen, Ns, Seen1), append(Queue, Ns, Queue1), null_bfs(Queue1, Seen1, Sources).
```

``cause_of/3`` identifies NPE causes (``Cause``) and their locations (``Loc``) for each null expression ``Expr`` at ``Line``.
The first cause is ``Expr`` itself, and the others are found by a breadth-first search over ``null_step/2``, hence they are ordered by the number of steps.

#### null_step((Expr, Line), (Source, Loc)).

*Rule definition*
```
null_step((E, L), (E1, L1)) :-
    transfer_step((E, L), (E1, L1)), E1 \== E, can_be_null(E1), \+ observed_not_null(E1, L1).

%DynamicAnalyzer observed another value than null.
observed_not_null(E, L) :-
    \+ null_val(E, L),
    (type_val(E, _, L) ; length_val(E, _, L) ; int_val(E, _, L) ; bool_val(E, _, L)), !.

%Assigned in the same method before the line (or anywhere, for a field).
transfer_step((V, line(C, N)), (E1, line(C1, N1))) :-
    is_var(V), assign(V, E1, line(C1, N1)),
    (name_ref(V, field) -> true
    ; C1 == C, find_method(M, line(C, N)), find_method(M, line(C, N1)), reaching_line(line(C, N1), line(C, N)), reaching_def(V, line(C1, N1), line(C, N))).
%Copied in the same expression (parenthesized, cast and conditional expressions).
transfer_step((E, L), (E1, L)) :- \+ is_var(E), assign(E, E1, L).
%Passed by a caller: the calls on the stack trace if the method is on it, any call otherwise.
transfer_step((P, _), (Arg, L1)) :-
    param(P, N, Method), method_invoc(MI, Method, L1), argument(Arg, N, MI),
    (trace(_, _, Method, _, _, target) ->
        once((trace(T, _, Method, _, F, target), trace(_, T, _, TraceLine, F, _), code_line(TraceLine, L1))) ; true).
transfer_step((P, _), (Arg, L1)) :- param(P, N, M), match_static_method(M, _, MI, L1), argument(Arg, N, MI).
%Returned by a method of the code base.
transfer_step((E, _), (Ret, L1)) :- method_invoc(E, Method, _), return(Ret, Method, L1).
transfer_step((E, _), (Ret, L1)) :- method_invoc(E, Method, _), runtime_target(E, Method, Target), return(Ret, Target, L1).
transfer_step((E, L), (Ret, L1)) :- match_static_method(Method, _, E, L), return(Ret, Method, L1).
```

``null_step/2`` is one step from an expression to an expression which its null value can come from.
``transfer_step/2`` describes the steps: an assignment, an expression copied in the same expression, an argument passed by a caller, and a returned value. The value can be returned by the method which the call names, or by the method of the observed runtime class (``runtime_target/3``, see Rules Using Observed Values).

### Rules to Rank Candidates

#### rank_causes(+Total, -Ranked).

*Parameters*
* ``Total``: a list of candidates need to be ranked.
* ``Ranked``: a list of ranked candidates.

*Rule definition*
```
rank_causes(Total, Ranked) :- 
    exclude(filter_cond, Total, Ranked).

filter_cond((_, _, _, Loc)) :- from_test(Loc), !.
filter_cond((_, _, _, Loc)) :- find_method(Method, Loc), arg_passing_method(Method), !.
```

``rank_causes/2`` excludes all candidates which fit to ``filter_cond/1``.
The order of candidates in ``Total`` is preserved: a cause closer to the null expression is ranked higher.
Note that ``find_method/2`` and ``from_test/1`` predicates are considered as rules to describe common behaviour (or knowledge) about programs, not specially designed for NPEs.


#### arg_passing_method(Method).

*Parameters*
* ``Method``: the id of a method which a candidate belongs.

*Rule definition*
```
arg_passing_method(Method) :-
    find_method_body(Method, Body),
    %if a return stmt. is the first, it should be the only one.
    stmt(_, return_statement, Body, (statements, 0), range(ClassId, _, _, Line, _)),
    %the return stmt has a method invoc, which directly passes a param. as an arg.
    return(Expr, _, line(ClassId, Line)),
    method_invoc(Expr, Callee, _),
    argument(Arg, _, Expr),
    param(Arg, _, Method),
    %Callee should be another method in the code base.
    method(Callee, _), !.
```

``arg_passing_method/1`` verifies whether ``Method`` is simply passing its arguments to another method.
First, it checks ``Method``'s body only contains a return statement.
Then if the return statement's expression is a method invocation which has arguments directly from parameters of ``Method``, this method is considered as an argument passing method.

## Common Rules (``common-rules.pl``)

### Rules to Produce Additional Facts

#### name_ref(Name, Type).

*Parameters*
* ``Name``: the id of a name reference.
* ``Type``: the type of ``Name``.

*Rule definition*
```
name_ref(Name, Type) :- name_ref(Name, Type, _, _), !.
```

``name_ref/2`` can simplify ``name_ref/4``.

#### expr(Expr) / expr(Expr, Code).

*Parameters*
* ``Expr``: the id of an expression.
* ``Code``: the actual code fragment of ``Expr``.

*Rule definition*
```
expr(Expr) :- expr(Expr, _), !.
expr(Expr, Code) :- 
    expr(Expr, _, _, _, _, Code) ;
    expr(Expr, _, _, Code) ;
    name(Expr, _, _, _, _, Code) ;
    literal(Expr, _, _, _, _, Code), !.
```

``expr/1`` and ``expr/2`` can be used to identify facts which represent expressions, and simplify them.

#### literal(Literal, Val).

*Parameters*
* ``Literal``: the id of a literal.
* ``Val``: the actual value of ``Literal``.

*Rule definition*
```
literal(Literal, Val) :- literal(Literal, _, _, _, _, Val), !.
```

``literal/2`` simplifies ``literal/6``.

#### code(CodeId, Parent, Range).

*Parameters*
* ``CodeId``: the id of a code entity.
* ``Parent``: the id of the parent code entity.
* ``Range``: the code range of this code entity.

*Rule definition*
```
code(CodeId, Parent, Range) :- 
    code(CodeId, _, Parent, _, Range) ;
    block(CodeId, _, Parent, _, Range) ;
    stmt(CodeId, _, Parent, _, Range) ;
    expr(CodeId, _, Parent, _, Range, _) ;
    name(CodeId, _, Parent, _, Range, _) ;
    literal(CodeId, _, Parent, _, Range, _).
```

``code/3`` can be used to identify facts which represent code entities, and simplify them.

#### assign(Name, Expr1, Line).

*Parameters*
* ``Name``: a name.
* ``Expr1``: another expression which can transfer its value to ``Expr``.
* ``Line``: the code line where ``Expr`` exists.

*Rule definition*
```
assign(Name, Expr1, Line) :- is_var(Name), ref(Name, Expr, Line), assign(Expr, Expr1, Line).
```

This is a rule to add a semantic fact ``assign/3`` for cases which in fact a ``Name``'s value is changed inside an expression ``Expr``.
For instance, in ``this.field1 = method1()``, the assignment actually changes the value of ``field1``, not the expression ``this.field1``.
Hence this rule augments collected facts for such cases.


#### is_var(Name).

*Parameters*
* ``Name``: a name.

*Rule definition*
```
is_var(Name) :- name_ref(Name, var) ; name_ref(Name, param) ; name_ref(Name, field), !.
```

``is_var/1`` verifies whether the given ``Name`` is a variable.
In here, a variable indicates variables, parameters and fields.

#### find_method(Method, line(Class, LineNum)).

*Parameters*
* ``Method``: a method which contains the given code line.
* ``Class``: a class which ``Method`` belongs.
* ``LineNum``: a line number of the code line.

*Rule definition*
```
find_method(Method, line(Class, LineNum)) :-
    method(Method, range(Class, _, _, StartLine, EndLine)),
    StartLine =< LineNum, EndLine >= LineNum, !.
```

``find_method/2`` identifies a method contains the given code line.

#### called_method(Method, MethodName, Line).

*Parameters*
* ``Method``: a method which contains the given code line.
* ``Class``: a class which ``Method`` belongs.
* ``LineNum``: a line number of the code line.

*Rule definition*
```
called_method(Method, MethodName, Line) :-
    method_invoc(_, Method, Line),
    name_ref(Method, method, MethodName, _).
```

``called_method/3`` identifies the id of a method ``Method`` using the given ``MethodName`` which is called at ``Line``.

#### find_method_body(+Method, -Body).

*Parameters*
* ``Method``: a method which contains the given code line.
* ``Body``: the id of a code block which is the body of ``Method``.

*Rule definition*
```
find_method_body(Method, Body) :-
    find_method_decl(Method, MethodDecl),
    block(Body, block, MethodDecl, body, _).
```

``find_method_body/2`` finds a code block which is the body of a given ``Method``.

#### find_method_decl(Method, MethodDecl).

*Parameters*
* ``Method``: a method which contains the given code line.
* ``MethodDecl``: the id of a code entity which indicates the declaration of ``Method``.

*Rule definition*
```
find_method_decl(Method, MethodDecl) :-
    method(Method, Range),
    code(MethodDecl, method_declaration, _, _, Range).
```

``find_method_decl/2`` finds a code entity which is the declaration of a given ``Method``.

### Rules to Handle Stack Trace Information

#### match_static_method(Method, StaticMethod, Expr, Line).

*Parameters*
* ``Method``: a method which is actually called at runtime.
* ``StaticMethod``: a method appeared in source code.
* ``Expr``: the method invocation which invokes ``Method``/``StaticMethod``.
* ``Line``: the code line of ``Expr``.

*Rule definition*
```
match_static_method(Method, StaticMethod, Expr, Line) :- 
    trace(Trace, _, Method, _, Failure, _),
    trace(_, Trace, _, Line, Failure, _), %this is the line calling the Method.
    name_ref(Method, method, MethodName, _), !,
    name_ref(StaticMethod, method, MethodName, _),
    StaticMethod \== Method,
    method_invoc(Expr, StaticMethod, Line), !.
```

``match_static_method/4`` matches dynamic and static methods called by the same method invocation.
It uses the code line appeared in stack traces, and matches dynamically called one with the one appeared at the same code line.

#### trace_line(Trace, Line, Failure).

*Parameters*
* ``Trace``: the id of a stack trace.
* ``Line``: the code line ``line/2`` appeared in the stack trace.
* ``Failure``: the id of test failure ``test_failure/3`` which ``Trace`` belongs.

*Rule definition*
```
trace_line(Trace, Line, Failure) :- trace(Trace, _, _, Line, Failure, _).
```

``trace_line/3`` simplifies ``trace/6``.

#### is_non_target(Trace).

*Parameters*
* ``Trace``: the id of a stack trace.

*Rule definition*
```
is_non_target(Trace) :-
    trace(Trace, _, _, _, _, non_target).
```

``is_non_target/1`` checks whether ``Trace`` is a non-target trace. (i.e., a method not from the code base.)

#### target_trace(Trace, Callee, Line, Failure).

*Parameters*
* ``Trace``: the id of a stack trace.
* ``Callee``: the id of a stack trace called at ``Line`` of ``Trace``.
* ``Line``: the code line of ``Trace``.
* ``Failure``: the id of test failure ``test_failure/3`` which ``Trace`` belongs.

*Rule definition*
```
target_trace(Trace, Callee, Line, Failure) :- trace(Trace, Callee, _, Line, Failure, target).
```

``target_trace/4`` can be used to retrieve information of target stack traces.

#### from_test(line(ClassId, _)).

*Parameters*
* ``ClassId``: the id of a class.

*Rule definition*
```
from_test(line(ClassId, _)) :- class(ClassId, ClassName), is_test_class(ClassName), !.
```

``from_test/1`` checks whether a given line ``line/2`` is from a test.


#### is_test_class(ClassName).

*Parameters*
* ``ClassName``: a class name.

*Rule definition*
```
is_test_class(ClassName) :- test_failure(_, ClassName, _).
```

``is_test_class/1`` checks whether a given class name indicates a test class using test failure information.

### Common Utilities

#### remove_duplicates(Total, Unique).

*Parameters*
* ``Total``: a list of elements.
* ``Unique``: a list of unique elements.

*Rule definition*
```
remove_duplicates([], []).
remove_duplicates([H|T], [H|Unique]) :-
    remove_all(H, T, Removed),
    remove_duplicates(Removed, Unique).

remove_all(X, List, Result) :-
    exclude(==(X), List, Result).
```

``remove_duplicates/2`` removes duplicate elements from a given list.
If there exist duplicates, only the first element will remain in ``Unique``.
The original order of elements in ``Total`` will be preserved based on the first appearances in ``Unique``.

## Rules for Index-related Exceptions (``oob-rules.pl``)

These rules handle ``IndexOutOfBoundsException`` (including ``ArrayIndexOutOfBoundsException`` and ``StringIndexOutOfBoundsException``) and ``NegativeArraySizeException``.
They are used when ``fault.kind=oob`` is set in ``config.properties``.
They use facts from source code and stack traces, so ``DynamicAnalyzer`` is not required. The bad index and the length are known only with its values.

#### find_oob_cause(Expr, Line, Cause, Loc).

The main query, with the same structure as ``find_npe_cause/4``.
``Expr`` is a bad index (or array size) expression at ``Line``, and ``Cause`` at ``Loc`` is a candidate cause.

#### oob(Expr, Line).

Identifies a bad index expression at a candidate line (``candidate_line/1``), with ``index_at/5``.
``Line`` is the line of code facts, which is matched with the trace line by ``code_line/2``:
javac can report another line of an expression or a simple statement spanning multiple lines (e.g., a multi-line condition), so lines of such expressions (up to 15 lines) are also considered.

* ``array_access``: ``Expr`` is the index of an array access at ``Line`` (the exception is thrown in the code base).
* ``method_arg``: ``Expr`` is an index argument of a method called at ``Line`` and appeared in stack traces (e.g., ``charAt()``, ``substring()``, ``List.get()``, ``System.arraycopy()``). ``index_param/4`` (method name, number of arguments, index argument, container) describes which arguments are indices, including static methods such as ``Character.codePointAt(seq, index)`` and constructors such as ``new String(chars, offset, count)``.
* ``array_creation``: ``Expr`` is a dimension of an array creation, for ``NegativeArraySizeException``.
* ``cursor_access``: ``Expr`` is a relative buffer operation called at ``Line`` (e.g., ``ByteBuf.readInt()``, ``skipBytes(n)``, ``ByteBuffer.get()``), whose current position is the implicit index; the receiver is the container. ``cursor_access/2`` is the knowledge about such methods (``read*``, ``skip*``, and ``get*`` without arguments).
* Explicit throw (``explicit_index_throw/2``): if the top frame is a ``throw`` statement of the code base creating the exception of the failure (e.g., ``if (!valid) throw new IndexOutOfBoundsException(...)``), ``Expr`` is the created exception. There is no index expression, and the causes are found from the conditions deciding the throw.

A candidate is excluded if its value can be computed statically (``static_int/2``) but differs from all bad indices observed by ``DynamicAnalyzer`` (``inconsistent_index/1``).

#### oob_cause_of(oob(Expr, Line), Cause, Loc).

* Direct: the bad index itself.
* Origin/Transfer: expressions providing the value of the bad index (``value_source/2``). ``value_step/2`` follows assignments in the same method (only those preceding the line, or in the same loop, by ``reaching_line/2``, and not overwritten before the line, by ``reaching_def/3``), arguments from callers appeared in stack traces, return values, and arithmetic operations.
* Bound check: conditions in the same method comparing the bad index variable (``bound_check/4``), e.g., a loop condition ``i <= a.length``.
* Container: the accessed container (it can be too short or empty) and expressions providing it.
* Caller: if the bad index (or its source) is a field, the invocation of the failing method in the caller's frame (``caller_invocation/3``). The object state may not be valid for the call, e.g., ``consume()`` without checking ``isEmpty()``.
* Guard: the condition of the innermost ``if`` statement whose then branch contains the access, or the line giving a constant index (``guard_of/3``).
* Bound source: expressions providing the value compared with the bad index, or with a value the bad index comes from (``index_bound/4``), e.g., ``cols`` in ``k < cols * rows``. The comparison is in the method where the value is used, which can be another method on the path of the value, e.g., ``len = buf.length - n`` in ``for (i = s; i < len; i++) ... return i;``, where the returned ``i`` becomes the bad index.
* Fall-through: if the access is in a ``switch`` case reached from the previous case without ``break``/``return``/``throw``, the end of the previous case (``falls_into/4``).
* Parameter validation: if the index or the container comes from a parameter, the last of the leading ``if`` statements validating parameters with ``return``/``throw`` (``last_validation/4``). A missing check is often added there.
* Range validation (dependence facts): the end of an early-exit ``if`` statement (its then branch returns or throws) that the access passed (``ctrl_ancestor/3`` on the ``false`` branch, before the access), whose condition compares a variable the bad index or the container depends on (``slice_var/3``, the backward slice over ``def_use/3``) with something other than ``null`` (``range_check_on/2``). The validation exists but misses a case, e.g., ``if (count > max) return ...;`` without ``count < 1``.

The following rules backtrack from the failure point to causes outside the failing line. They follow dependences (value, control and field state) and give each cause its distance from the failure point (``cause_distance/2``).

* Controlling condition (dependence facts): a condition the access is control dependent on (``controlling_cond/3``), except conditions only checking ``null`` (``null_check/1``).
* Source bound check: a relational condition in another method comparing a value source of the bad index or the container (``source_bound_check/5``), e.g., a loop bound in the method computing the index. ``value_step/2`` also follows shift and bitwise operations, and a value returned by a library method (no declaration in the code base) is followed to its receiver when the receiver is a field or a local variable (e.g., ``indexMap.get(key)``, ``i.intValue()``).
* Field state: if the container or a value source of the index is a field (``state_fields/3``), the writes to the field by methods called earlier in a trace frame (before its line, or in the same loop; ``earlier_call/2``), including methods they call up to 4 calls deep (``reached_methods/2``). A write is an assignment to the field or a call changing a container field (``container_mutator/1``, e.g., ``keys.remove(i)``). The conditions deciding such a write, or a call reaching such a write, are also causes (``update_guard/5``): a guarded update can leave the field stale, e.g., ``if (index < keys.size() - 1) rebuildIndex();``.
* Explicit throw: the value sources of the variables in a condition deciding the throw (``throw_cond_source/5``).
* Cursor movement: for a cursor access, the earlier cursor accesses on the same buffer reaching the access (``cursor_move/5``), in the same method and in callers on stack traces passing the buffer as an argument (``cursor_scope/4``, up to 3 callers).
* Caller guard: the conditions deciding the call to the next frame in callers on stack traces (``caller_guard/4``, up to 3 frames, tests excluded). The failing method may be called when it should not be.

The location of a cause is the first line of the innermost statement containing it (``statement_loc/3``), since a statement can span multiple lines.
For an ``if`` statement given at its end, its first line (the condition) is also given (``cause_loc/3``).

#### rank_oob_causes(Total, Ranked).

Candidates are filtered by ``from_test/1`` and ``arg_passing_method/1`` as in NPE rules (and non-integer literals).
Then candidates are ordered by four criteria, in this order. The criteria come from one question,
where the propagation of the bad value can be blocked, and not from the bugs used for evaluation.

1. Evidence tier (``evidence_tier/2``): what supports that the location is wrong.
   1. Failure evidence: the operation at the cause produces the violation (most of these patterns need the values observed by ``DynamicAnalyzer``)
      (index equals length: ``off_by_one_bound``, ``inclusive_length_bound``, ``length_as_index``, ``plus_one_index``;
      negative index: ``negative_arithmetic``;
      length 0: ``literal_index_on_empty``, ``guarded_literal_on_empty``).
   2. Code evidence: the code relates the index to the bound of something else, or the check is stale
      (``mismatched_length_bound``, ``mismatched_source_bound``, ``creation_size_mismatch``,
      ``stale_length_check``, ``constant_index_on_created``).
   3. Incomplete block: an existing check on the path lets the bad value pass
      (``unchecked_bound``, ``incomplete_range_validation``, ``insufficient_guard``, ``case_fall_through``),
      or the bad value (or state) enters the failing method from a caller which does not check it, so the caller is
      responsible for the violated precondition (``caller_argument``, ``field_state_caller``).
   4. No evidence other than being on the propagation path.

   ``off_by_one_bound`` and ``inclusive_length_bound`` hold only if the condition allows the index to reach
   the length of the accessed container: ``index <= length`` or ``length >= index``, where the index side is the bad index
   or a variable providing its value (``index_var/3``), and the other side is the length of the container accessed at the
   failure point (``accessed_length/4``, ``same_container/4``). The length can be copied through variables, arguments and
   return values in any number of steps (``traced_length/4``, ``copy_step/2``), but not through arithmetic: ``length - 1`` is not a length.

   Patterns in the same tier have no order among them.
2. Blocking capability (``blocking_class/2``): 1 if a change at the cause alone can change or stop the bad value,
   that is, the access itself, an expression computing a value (arithmetic, a call result, a literal, a length,
   an array creation, a call to the next frame), a field write or a cursor movement, and a condition testing a name
   in the slice of the bad value (``slice_names/3``: the index, the container, names in their value sources,
   variables and fields they depend on, and the receivers of calls along stack traces).
   2 for a plain copy (a variable read, a parenthesized or cast expression), a field write overwritten before the
   failure by a later call assigning the same field (``overwritten_write/4``, using the execution order of calls in
   trace frames, ``call_order/2``), and a condition testing nothing in the slice.
3. Distance from the failure point (``cause_distance/2``).
4. The standard order of terms (``sort/2``) for candidates with the same evidence, blocking capability and distance. It only makes the order the same in every run.

The distance is 0 for the bad index and the container, the number of value steps for value sources (``source_steps/2``), 1 for conditions controlling the access or comparing the index, the number of value steps plus 1 for source bound checks and the sources of throw conditions, the call depth plus 2 for field state writes and their guards, the caller depth plus 2 for cursor movements, the frame depth plus 1 for caller guards, and 3 for the other causes.

``slice_names/3``, ``value_source/2``, ``bound_check/4``, ``index_var/3``, ``name_in/2``, ``slice_var/3``, ``ctrl_ancestor/3``, ``source_steps/2`` and the field state rules (``field_state_writes/3``, ``state_fields/3``, ``earlier_callees/1``, ``callee_writes/2``, ``reached_methods/2``, ``method_calls/2``, ``method_writes/2``) are tabled, and the tables are cleared for each query.
Rules using dependence facts need the statements of untaken branches, so they work with ``covered.only=false`` (as for D4J bugs without test execution); with ``covered.only=true``, uncovered statements have no ids.

### Ranking of Type Errors (``rank_cast_causes/2``, ``cast-rules.pl``)

The four criteria above are used, with the following differences.

* The object which is cast or stored is a part of the failing operation (``failure_op/3``), as the cast itself, with blocking capability 1. The exception says that this object does not have the type.
* The object comes before the operation (``wrong_object/3``), as the null expression comes before its dereference: the distance is 0 for the object, and 1 for the cast, the store or the call and its other parts. ``unguarded_cast`` is evidence for the object.
    * ``(T) x``: ``x``. A cast without cast syntax (e.g., a generic return value): the call which returned the object.
    * Array store ``a[i] = v``: ``v``. ``System.arraycopy``: the source array. Other calls (e.g., ``Integer.class.cast(value)``): the arguments.
* Creating an object with its own type is no evidence, since the creation can be right for the other uses of the object. The creations stay candidates, ordered by the distance.
* An object never changes its type. ``null`` (a cast of ``null`` does not fail) and literals which cannot give an object of the observed type are excluded (``impossible_object/1``), except for array stores.

Evidence tiers:
1. The creation of the array which rejects a store (``array_creator``).
2. The cast has no type check on its path (``unguarded_cast``), a check on its path tests another type (``mismatched_type_check``), or a condition decides whether an object of the observed type which reaches the cast is created (``producer_selection``).
3. A condition selects a creation of the observed type which is not connected by value transfer (``origin_selection``).
4. No evidence other than being on the propagation path.

### Ranking of Explicitly Thrown Exceptions (``rank_precond_causes/2``, ``precond-rules.pl``)

Candidates are ordered by the distance from the check (``cause_distance/2``), and by the standard order of terms for ties. There are no evidence tiers and no blocking capability.
An argument made in the call of the failing method comes before all others (``made_in_call/1``).

The distance is 0 for the throw statement, the check deciding it, and a checked call with its arguments; the number of value steps for value sources; 1 for the conditions controlling the check; 2 for the conditions deciding the throw indirectly;
as above for source bound checks, field state writes and caller guards; and 3 for the other causes, which include the variables read in the check.

``made_in_call(Cause)``: a rejected parameter of the failing method gets a literal or a computed value (an expression other than a name) in the call. By design by contract, the check only rejects a wrong argument, and the caller which made the argument is responsible for it.
* ``createCopy(0, size() - 1)``: ``0`` and ``size() - 1`` come before the check ``end < start`` in ``createCopy``.
* ``parse(buffer)``: the caller only passes ``buffer`` on, so that it is ordered by the distance. A name in parentheses or in a cast is also passed on.
* A method which only calls another method with its own parameters (``arg_passing_method/1``, e.g., ``return find(name, true)``) stays excluded, also with a literal among the arguments.

### Conditions on the Path to the Failure (``common-rules.pl``)

The conditions which let the execution reach the failure are added after all ranked candidates, for every kind of failure. They never change the order of the ranked candidates, and a condition which is a candidate already is not added again.

* ``path_cond(Depth, Near, Cond, Loc)``: the condition of an ``if``, a loop or a ``switch`` around the line of a stack frame, or of an earlier exit from the method or the loop. They are found with ``control_dep/3`` transitively, and ordered by the frame (from the failing method to its callers), then from the nearest one to the line.
* ``path_depth(Max)``: the frames which are used. The conditions of the failing method are always used. The conditions of a caller are used only while a value followed by the rules (``tracked_value/1`` of each kind) is a parameter of the method which it called, since a caller which did not pass the wrong value has no influence on it.
* ``failing_line(Line)``: the line where the failing method starts. For explicitly thrown exceptions, it is the frame of the failure point; for other failures, the first frame of the code under test.
* ``return_path_cond(Shown, I, Near, Cond, Loc)``: for the ``I``-th ranked candidate which is a return statement outside the test, i.e., a value followed into a method which returned already, the conditions which decided that the return was reached. They come after the conditions of the stack trace.
* ``added_path_cond(Shown, Cause, Loc)``: the conditions of both kinds which are not among the candidates shown already.

### Rules Using Observed Values

These rules have an effect only when the facts of ``DynamicAnalyzer`` are used.

* ``runtime_target(MI, Method, Target)`` (``common-rules.pl``): the method ``Target`` which the call ``MI`` of ``Method`` runs, if the runtime class of its receiver was observed, e.g., for a call through an interface. It has the same name and parameter types in that class. The rules follow the values returned by ``Target``, for NPEs (``transfer_step/2``) and the other kinds (``dispatch_target/3``).
* ``observed_index(Index)``, ``observed_length(Length)`` (``oob-rules.pl``): an index out of the range of its container, and the length of the container.
* ``valid_index(Expr, TraceLine, Line)`` (``oob-rules.pl``): an index in the range of its container did not cause the failure.
* ``observed_type(Type)`` (``cast-rules.pl``): the runtime type of the object which is cast or stored. It gives the creations of such an object (``type_origin/2``) and the conditions selecting them (``producer_cond/5``), and excludes literals which cannot give it (``impossible_object/1``).
* ``undecisive_operand(Cond, Loc, Operand)`` (``precond-rules.pl``, ``deciding_part/3``): an operand of ``&&`` or ``||`` whose observed value differs from the value of the condition did not decide the check, so that its variables are not followed.

## Rules Shared by Index, Precondition and Type Exceptions (``backtrack-rules.pl``)

The value transfer, the slice, the caller and field state rules, and the ranking criteria described above are in ``backtrack-rules.pl``, since the principle is the same for the three kinds: a bad value (or state) was made somewhere, and was not blocked before the failure point.
Each kind defines the following hooks for a failure point ``(Expr, Line)``.

* ``slice_start(Expr, Line, (X, L))``: a value ``X`` at ``L`` which the failure depends on, where backtracking starts.
* ``failure_op(Expr, Line, Cause)``: the operation at the failure point itself (distance 0).
* ``point_use(Expr, Line, Part, Node)``: a variable used by the failing operation (or its check) at a CFG node, for the slice over ``def_use/3``.
* ``wrong_object(Expr, Line, Object)``: the object which the failing operation rejects, ranked before the operation (optional, type exceptions).
* ``tracked_value(X)``, ``failing_line(Line)``: the values followed by the rules, and the line of the failing method, for the conditions on the path to the failure.
* ``kind_blocking_class/2``, ``cause_distance_candidate/5``, ``kind_value_step/2``: blocking capability, distances and value steps of the kind (optional).
* ``evidence_patterns(Tiers)``: the names of the patterns in each evidence tier. The patterns are called by name.

## Rules for Precondition Exceptions (``precond-rules.pl``)

These rules handle exceptions thrown by a check which rejects an argument or the state of an object, e.g., ``IllegalArgumentException``, ``IllegalStateException``, ``UnsupportedOperationException``, ``NumberFormatException`` and ``NoSuchElementException`` (``fault.kind=precond``).

* Main query: ``find_precond_cause(Expr, Line, Cause, Loc)``.
* Failure point (``failure_point/3``): a throw statement in the code base (``throw``), a call to a library method or an exception helper which made the check (``call``), or the statement at the top frame when the exception is not created there (``stmt``).
* Causes: the failure point, the conditions deciding the throw (``point_cond/4``), the arguments of a checked call, conditions deciding the throw indirectly (``branch_cond/4``), an earlier validation which misses a case, the origins of the rejected values, conditions on them in other methods, writes to a rejected state, conditions deciding the call in callers, and where the object with the rejected state comes from.
* Ranking: by the distance from the check, see ``rank_precond_causes/2`` above.

## Rules for Type Exceptions (``cast-rules.pl``)

These rules handle ``ClassCastException`` and ``ArrayStoreException`` (``fault.kind=cast``).

* Main query: ``find_cast_cause(Expr, Line, Cause, Loc)``.
* Failure point (``failure_point/3``): a cast expression (``cast``), an array store (``store``), a call to a library method which made the cast or the store (``call``), or a call whose result is cast implicitly (``implicit``).
* Causes: the failure point, conditions deciding it, the origins of the object (also through fields and containers), creations of an object of the observed type which are not connected by value transfer, and conditions deciding whether such an object is created.
* Ranking: see ``rank_cast_causes/2`` above.
