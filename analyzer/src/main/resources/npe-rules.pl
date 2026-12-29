:- style_check(-discontiguous).

%Common rules (stack traces, value transfer, code facts, utilities).
:- include('common-rules.pl').

% *** Rules for identifying NPE causes. ***
find_npe_cause(Expr, Line, Cause, Loc) :- 
    abolish_all_tables,
    findall((Expr, Line, Cause, Loc), npe_cause(Expr, Line, Cause, Loc), TotalCauses),
    remove_duplicates(TotalCauses, UniqueCauses),
    rank_causes(UniqueCauses, RankedCauses),
    (member((Expr, Line, Cause, Loc), RankedCauses)
    ; findall((X, L), member((_, _, X, L), RankedCauses), Shown), added_path_cond(Shown, Cause, Loc), Expr = Cause, Line = Loc).

:- dynamic exception/2.
:- dynamic array_access/4.
:- dynamic binop/5.

:- table npe_start/1.

% --- Where the localization starts. ---
%npe_start(Start) - what identifies the null expression at the failing line:
%observed - a null value observed by DynamicAnalyzer (null_val/2),
%line - the expressions of the failing line which can be null (static facts only).
npe_start(Start) :-
    (npe(_, _) -> Start = observed
    ; Start = line).

%The null value is followed in the same way from every start, through every expression which can be null.
%Observed values only exclude the expressions which were not null.
npe_cause(Expr, Line, Cause, Loc) :-
    npe_start(Start),
    (Start == observed -> npe(Expr, Line) ; suspicious_expr(Expr, Line)),
    cause_of(npe(Expr, Line), Cause, Loc).

%Rules to idenitfy the null expression.
npe(Expr, Line) :- candidate_line(Line), find_null_expr(Expr, Line).

find_null_expr(Expr, Line) :- 
    findall((Expr, Line), null_arg_passed(Expr, Line) ; null_ref(Expr, Line), Candidates),
    remove_duplicates(Candidates, NullExprs),
    member((Expr, Line), NullExprs).
null_arg_passed(Expr, Line) :-
    trace_called_method(_, M, Line),
    find_null_arg(Expr, Line, _, M).
find_null_arg(Expr, Line, MI, M) :-
    findall((Expr, Line, MI, M), null_arg(Expr, Line, MI, M), NullArgs),
    remove_duplicates(NullArgs, Unique),
    member((Expr, Line, MI, M), Unique).
null_arg(Expr, Line, MI, M) :-
    null_val(Expr, Line),
    argument(Expr, _, MI),
    method_invoc(MI, M, Line).

null_ref(Expr, Line) :- 
    ref(Expr, _, Line), null_val(Expr, Line).

% --- Null expressions identified without observed values. ---
%suspicious_expr(Expr, Line) - Expr at the failing line can be null.
suspicious_expr(Expr, Line) :-
    candidate_line(TraceLine),
    findall(E-L, suspicious_at(TraceLine, E, L), Exprs),
    member(Expr-Line, Exprs).

%The method called at the failing line raised the exception: one of its arguments can be null.
%Otherwise (or without such an argument), the expressions dereferenced at the line.
suspicious_at(TraceLine, Expr, Line) :-
    findall(E-L, (code_line(TraceLine, L), called_with(TraceLine, L, E), can_be_null(E)), Args),
    (Args \== [] -> member(Expr-Line, Args)
    ; dereferenced(Expr, _, TraceLine, Line), can_be_null(Expr)).
called_with(TraceLine, Line, Arg) :-
    trace(_, Callee, _, TraceLine, Failure, _),
    (trace(Callee, _, Method, _, Failure, target)
    ; trace(Callee, _, Name, _, Failure, non_target), name_ref(Method, method, Name, _)),
    method_invoc(MI, Method, Line), argument(Arg, _, MI).

dereferenced(Expr, Parent, TraceLine, Line) :- code_line(TraceLine, Line), ref(Expr, Parent, Line).

%can_be_null(Expr) - nothing in the code shows that Expr is not null.
can_be_null(E) :- null_literal(E), !.
can_be_null(E) :- (is_var(E) ; name_ref(E, q_name)), !, \+ primitive_var(E).
can_be_null(E) :- method_invoc(E, M, _), !, \+ expr(E, class_instance_creation, _, _, _, _), \+ primitive_method(M).
can_be_null(E) :- array_access(E, _, _, _), !.
can_be_null(E) :- expr(E, Kind, _, _, _, _),
    memberchk(Kind, [parenthesized_expression, cast_expression, conditional_expression, assignment, field_access]).
%Declared with a primitive type.
primitive_var(V) :- name(V, _, Decl, name, _, _), code(Decl, Kind, Parent, _, _),
    (Kind == variable_declaration_fragment -> D = Parent ; D = Decl), code(_, primitive_type, D, type, _), !.
primitive_method(M) :- find_method_decl(M, Decl), code(_, primitive_type, Decl, return_type2, _), !.

%cause_of(npe(Expr, Line), Cause, Loc) - Expr itself, then the expressions its null value can come from,
%from the nearest one to the farthest one (the number of steps).
cause_of(npe(Expr, Line), Cause, Loc) :- null_sources([(Expr, Line)], Sources), member((Cause, Loc), Sources).

%The start and all sources of its null value in the order of the number of steps.
null_sources(Start, Sources) :- null_bfs(Start, Start, Sources).
null_bfs([], Seen, Seen).
null_bfs([S|Queue], Seen, Sources) :-
    findall(N, (null_step(S, N), \+ memberchk(N, Seen)), Ns0), remove_duplicates(Ns0, Ns),
    append(Seen, Ns, Seen1), append(Queue, Ns, Queue1), null_bfs(Queue1, Seen1, Sources).

%null_step((Expr, Line), (Source, Loc)) - a null value of Expr can come from Source.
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

%The label of the start, to divide the results of an experiment.
start_label(Start) :- npe_start(Start).

%The causes are already ordered by the number of steps: only the ones which cannot be the fault are excluded.
rank_causes(Total, Ranked) :- exclude(filter_cond, Total, Ranked).

filter_cond((_, _, _, Loc)) :- from_test(Loc), !.
filter_cond((_, _, _, Loc)) :- find_method(Method, Loc), arg_passing_method(Method), !.

%Generate simple, direct messages for FL results.
explain((X, L, Cause, Code, Loc), Explanation) :-
    format(atom(Explanation), 'NPE(~q is null at ~q) might be caused by ~q (~q) at ~q.', [X, L, Cause, Code, Loc]).
explain([], []).
explain([(X, L, Cause, Code, Loc)|RestTuples], [Explanation|RestExplanations]) :-
    explain((X, L, Cause, Code, Loc), Explanation),
    explain(RestTuples, RestExplanations).    

%Values followed by the rules, and the line of the failing method (path_depth/1).
tracked_value(X) :- npe_cause(_, _, X, _).
failing_line(_) :- fail.
