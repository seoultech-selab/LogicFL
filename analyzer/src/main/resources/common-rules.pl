% Common rules shared by all LogicFL rule sets.
% These rules describe facts collection format, stack traces, and common behaviour of programs.

:- style_check(-discontiguous).

:- multifile assign/3.
:- multifile class/2.
:- multifile method/2.
:- multifile expr/4.
:- multifile expr/6.
:- multifile name/6.
:- multifile literal/6.
:- multifile name_ref/4.
:- multifile code/3.
:- multifile code/5.
:- multifile block/5.
:- multifile stmt/5.
:- multifile test_failure/3.
:- multifile trace/6.

%Values observed by DynamicAnalyzer (see fact-specification.md). No fact means that a value was not observed.
:- dynamic null_val/2.
:- dynamic bool_val/3.
:- dynamic int_val/3.
:- dynamic length_val/3.
:- dynamic type_val/3.

:- dynamic ref/3.
:- dynamic val/3.
:- dynamic argument/3.
:- dynamic method_invoc/3.
:- dynamic return/3.
:- dynamic param/3.
:- dynamic throw/3.
:- dynamic throw/2.
:- dynamic log_msg/1.
%Intra-procedural dependence facts (DependenceAnalyzer).
:- dynamic control_dep/3.
:- dynamic def_use/3.
:- dynamic array_access/4.

%Identify candidate lines using trace information.
candidate_line(Line) :- test_failure(Failure, _, _),
    first_target_trace(_, Line, Failure).
first_target_trace(Trace, Line, Failure) :- 
    target_trace(Trace, Failure, Line, Failure), 
    \+throw_at_line(Line).
first_target_trace(Trace, Line, Failure) :- 
    target_trace(Trace, Next, Line, Failure),
    Next \== Failure,
    (is_non_target(Next) ; 
    	trace_line(Next, NextLine, Failure),
    	throw_at_line(NextLine)), !.
throw_at_line(line(ClassId, LineNum)) :- stmt(_, throw_statement, _, _, range(ClassId, _, _, LineNum, _)).

%Expr is a null argument of the invocation MI, calling the method M at Line.
trace_called_method(Trace, Method, Line) :-
    trace(Trace, Callee, _, Line, Failure, _),
    (trace(Callee, _, Method, _, Failure, target) ;
        (trace(Callee, _, MethodName, _, Failure, non_target),
        called_method(Method, MethodName, Line))).

%Rules for common conditions used to exclude candidates.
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

%Rules for analyze and extract info. from collected facts
name_ref(Name, Type) :- name_ref(Name, Type, _, _), !.
expr(Expr) :- expr(Expr, _), !.
expr(Expr, Code) :- 
    expr(Expr, _, _, _, _, Code) ;
    expr(Expr, _, _, Code) ;
    name(Expr, _, _, _, _, Code) ;
    literal(Expr, _, _, _, _, Code), !.
literal(Literal, Val) :- literal(Literal, _, _, _, _, Val), !.
code(CodeId, Parent, Range) :- 
    code(CodeId, _, Parent, _, Range) ;
    block(CodeId, _, Parent, _, Range) ;
    stmt(CodeId, _, Parent, _, Range) ;
    expr(CodeId, _, Parent, _, Range, _) ;
    name(CodeId, _, Parent, _, Range, _) ;
    literal(CodeId, _, Parent, _, Range, _).

assign(Name, Expr1, Line) :- is_var(Name), ref(Name, Expr, Line), assign(Expr, Expr1, Line).
null_literal(E) :- literal(E, null).
is_var(Name) :- name_ref(Name, var) ; name_ref(Name, param) ; name_ref(Name, field), !.
find_method(Method, line(Class, LineNum)) :-
    method(Method, range(Class, _, _, StartLine, EndLine)),
    StartLine =< LineNum, EndLine >= LineNum, !.
called_method(Method, MethodName, Line) :-
    method_invoc(_, Method, Line),
    name_ref(Method, method, MethodName, _).
find_method_body(Method, Body) :-
    find_method_decl(Method, MethodDecl),
    block(Body, block, MethodDecl, body, _).
find_method_decl(Method, MethodDecl) :-
    method(Method, Range),
    code(MethodDecl, method_declaration, _, _, Range).

%A call on a receiver whose runtime class was observed (a dynamic value) runs the method of that class with the
%same name and parameter types (e.g., a call through an interface or a superclass whose implementation has returned).
runtime_target(MI, Method, Target) :-
    ref(Recv, MI, Line), type_val(Recv, Type, Line), class(C, Type),
    name_ref(Method, method, Name, Key),
    once(sub_atom(Key, B, 2, _, ';.')), B1 is B + 2, sub_atom(Key, B1, _, 0, Sig),
    name_ref(Target, method, Name, Key2), Target \== Method,
    atom_concat(Prefix, Sig, Key2), sub_atom(Prefix, _, 2, 0, ';.'),
    method(Target, range(C, _, _, _, _)).

%Handling stack trace information.
match_static_method(Method, StaticMethod, Expr, Line) :- 
    trace(Trace, _, Method, _, Failure, _),
    trace(_, Trace, _, Line, Failure, _), %this is the line calling the Method.
    name_ref(Method, method, MethodName, _), !,
    name_ref(StaticMethod, method, MethodName, _),
    StaticMethod \== Method,
    method_invoc(Expr, StaticMethod, Line), !.
trace_line(Trace, Line, Failure) :-
    trace(Trace, _, _, Line, Failure, _).
is_non_target(Trace) :-
    trace(Trace, _, _, _, _, non_target).
target_trace(Trace, Callee, Line, Failure) :-
    trace(Trace, Callee, _, Line, Failure, target).
from_test(line(ClassId, _)) :-
    class(ClassId, ClassName), is_test_class(ClassName), !.
is_test_class(ClassName) :-
    test_failure(_, ClassName, _).


%Expressions and simple statements containing a line.
multi_line_part(ClassId, Num, Start, End) :-
    expr(_, _, _, _, range(ClassId, _, _, Start, End), _),
    Start =< Num, Num =< End.
multi_line_part(ClassId, Num, Start, End) :-
    stmt(_, Kind, _, _, range(ClassId, _, _, Start, End)),
    memberchk(Kind, [return_statement, expression_statement, variable_declaration_statement,
        throw_statement, constructor_invocation, super_constructor_invocation]),
    Start =< Num, Num =< End.

%Conditions (or other expressions) of a statement starting at the line, e.g., if (\n cond).
multi_line_part(ClassId, Num, Start, End) :-
    stmt(Stmt, _, _, _, range(ClassId, _, _, Num, _)),
    expr(_, _, Stmt, Loc, range(ClassId, _, _, Start, End), _),
    Loc \= (_, _), Loc \== body.

%code_line(TraceLine, Line) - code facts at Line can be executed at TraceLine.
%Code facts use the first line of each expression, while a stack trace can report
%another line of an expression spanning multiple lines (e.g., a condition of an if statement).
%Expressions longer than 15 lines (e.g., anonymous classes) are not considered.
code_line(Line, Line).
code_line(line(ClassId, TraceNum), line(ClassId, Num)) :-
    integer(TraceNum),
    aggregate_all(bag(Start-End), (multi_line_part(ClassId, TraceNum, Start, End),
        Start < End, End - Start =< 15), Ranges),
    Ranges \== [],
    pairs_keys_values(Ranges, Starts, Ends),
    min_list(Starts, First), max_list(Ends, Last),
    between(First, Last, Num),
    Num \== TraceNum.

%An assignment at Line1 can reach Line, if it precedes Line or both are in the same loop.
reaching_line(line(C, N1), line(C, N)) :- N1 =< N, !.
reaching_line(line(C, N1), line(C, N)) :-
    stmt(_, Kind, _, _, range(C, _, _, Start, End)),
    memberchk(Kind, [for_statement, while_statement, do_statement, enhanced_for_statement]),
    Start =< N, N =< End, Start =< N1, N1 =< End, !.

%reaching_def(V, Line1, Line) - the value assigned to V at Line1 is not overwritten before Line (dependence facts).
%Fields and elements of arrays are not followed by def_use/3, so writes to them are always kept,
%and so is an assignment if there is no dependence fact for the use.
reaching_def(V, _, _) :- name_ref(V, field), !.
reaching_def(V, Line1, _) :- array_access(E, V, _, Line1), assign(E, _, Line1), !.
reaching_def(V, Line1, Line) :-
    access_node(Line, Use), once(def_use(V, _, Use)), access_node(Line1, Def), !,
    def_reaches(V, [Use], [Use], Def).
reaching_def(_, _, _).

%Backwards from the uses, also through definitions using the earlier value (e.g., v += 1).
def_reaches(V, Uses, Seen, Def) :-
    findall(D, (member(U, Uses), def_use(V, D, U)), Ds0), sort(Ds0, Ds),
    (memberchk(Def, Ds) -> true
    ; subtract(Ds, Seen, New), New \== [], append(New, Seen, Seen1), def_reaches(V, New, Seen1, Def)).

%The CFG node (statement, or a part of a for statement) of an access at Line.
access_node(line(C, N), Node) :-
    aggregate_all(min(Size, S), (stmt(S, Kind, _, _, range(C, _, _, Start, End)),
        Kind \== block, Start =< N, N =< End, Size is End - Start), min(_, Stmt)),
    (stmt(Stmt, for_statement, _, _, _) ->
        expr(Node, _, Stmt, _, range(C, _, _, S1, E1), _),
        S1 =< N, N =< E1, (control_dep(Node, _, _) ; def_use(_, _, Node)), !
    ; Node = Stmt).

%Common utilities for convenience.
remove_duplicates([], []).
remove_duplicates([H|T], [H|Unique]) :-
    remove_all(H, T, Removed),
    remove_duplicates(Removed, Unique).

remove_all(X, List, Result) :-
    exclude(==(X), List, Result).

logging(Message) :- format(atom(M), '~w', [Message]), assertz(log_msg(M)).
logging(Message, Arg) :- format(atom(M), Message, Arg), assertz(log_msg(M)).

pop_log(Messages) :-
    findall(M, log_msg(M), Messages),
    retractall(log_msg(_)).

%Conditions on the path to the failure, appended after the ranked candidates.
%path_cond(Depth, Near, Cond, Loc) - Cond decided that the execution reached the line of the frame Depth of the stack trace:
%the condition of an if, a loop or a switch around the line, or of an earlier exit from the method or the loop.
%The frames up to path_depth/1 are used. The conditions are ordered by the frame (from the failing method to its callers),
%and in a frame from the nearest one above the line to the farthest one.
path_cond(Depth, Near, Cond, line(C, Start)) :-
    test_failure(F, _, _),
    findall(L, (trace(_, _, _, L, F, target), \+ from_test(L)), Lines), %in the order of the stack trace
    nth1(Depth, Lines, line(C, N)),
    path_depth(Max), Depth =< Max,
    once(access_node(line(C, N), Node)),
    path_nodes([Node], [Node], Nodes),
    member(CondNode, Nodes), CondNode \== Node,
    path_node_cond(CondNode, Cond, line(C, CN)),
    aggregate_all(min(Size, S), (stmt(_, _, _, _, range(C, _, _, S, E)), S =< CN, CN =< E, Size is E - S), min(_, Start)),
    Near is abs(N - Start).

path_nodes([], Seen, Seen).
path_nodes([X|Queue], Seen, Nodes) :-
    findall(Y, (control_dep(X, Y, _), \+ memberchk(Y, Seen)), Ys0), sort(Ys0, Ys),
    append(Seen, Ys, Seen1), append(Queue, Ys, Queue1), path_nodes(Queue1, Seen1, Nodes).

path_node_cond(S, Cond, line(C, L)) :- stmt(S, _, _, _, _), !,
    (expr(Cond, _, S, expression, range(C, _, _, L, _), _) ; name(Cond, _, S, expression, range(C, _, _, L, _), _)).
path_node_cond(Cond, Cond, line(C, L)) :- expr(Cond, _, _, _, range(C, _, _, L, _), _), !.

%return_path_cond(Shown, I, Near, Cond, Loc) - for the I-th candidate shown which is a return statement outside the test
%(a value followed into a method which returned already), the conditions which decided that the return was reached,
%as path_cond/4 does for a line of the stack trace. They come after the conditions of the stack trace.
return_path_cond(Shown, I, Near, Cond, line(C, Start)) :-
    nth1(I, Shown, (_, line(C, N))), \+ from_test(line(C, N)),
    once(stmt(_, return_statement, _, _, range(C, _, _, N, _))),
    once(access_node(line(C, N), Node)),
    path_nodes([Node], [Node], Nodes),
    member(CondNode, Nodes), CondNode \== Node,
    path_node_cond(CondNode, Cond, line(C, CN)),
    aggregate_all(min(Size, S), (stmt(_, _, _, _, range(C, _, _, S, E)), S =< CN, CN =< E, Size is E - S), min(_, Start)),
    Near is abs(N - Start).

%added_path_cond(Shown, Cause, Loc) - the conditions which are not among the candidates shown already.
added_path_cond(Shown, Cause, Loc) :-
    findall((D, Near, Cond, L), path_cond(D, Near, Cond, L), All), sort(All, Sorted),
    findall((I, Near, Cond, L), return_path_cond(Shown, I, Near, Cond, L), RAll), sort(RAll, RSorted),
    append(Sorted, RSorted, Sorted2),
    findall((Cond, L), member((_, _, Cond, L), Sorted2), Conds0), remove_duplicates(Conds0, Conds),
    member((Cause, Loc), Conds), \+ memberchk((Cause, Loc), Shown).

%path_depth(Max) - the frames whose conditions are used: the failing method, and each caller as long as
%a followed value (tracked_value/1 of the fault kind) is a parameter of the method which it called.
:- table path_depth/1.
path_depth(Max) :-
    test_failure(F, _, _),
    findall(M-L, (trace(_, _, M, L, F, target), \+ from_test(L)), Frames),
    (failing_line(L0), nth1(D0, Frames, _-L0) -> true ; D0 = 1),
    findall(X, tracked_value(X), Vs0), sort(Vs0, Values),
    passed_up(D0, Frames, Values, Max).
passed_up(D, Frames, Values, Max) :-
    (nth1(D, Frames, M-_), param(P, _, M), memberchk(P, Values) -> D1 is D + 1, passed_up(D1, Frames, Values, Max)
    ; Max = D).
