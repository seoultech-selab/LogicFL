:- style_check(-discontiguous).

%Backtracking from a failure point and ranking by blocking points, shared by fault kinds
%(includes the common rules: stack traces, value transfer, code facts, utilities).
:- include('backtrack-rules.pl').

%Tabled to reuse results while ranking candidates (tables are cleared for each query).
:- table failure_point/3, point_cond/4, exception_helper/1.

% *** Rules for identifying causes of explicitly thrown standard exceptions (fault.kind=precond). ***
% IllegalArgumentException, IllegalStateException, UnsupportedOperationException, NumberFormatException,
% NoSuchElementException, ConcurrentModificationException, etc.
% A check rejects an argument or the state of an object and throws the exception.
% The rules start from the check (the failure point), and backtrack to where the rejected value or state
% was made, or should have been blocked. They use facts from source code and stack traces.
% Values observed by DynamicAnalyzer are used to leave out parts of the check which did not decide it.
find_precond_cause(Expr, Line, Cause, Loc) :-
    abolish_all_tables,
    findall((Expr, Line, Cause, Loc), (precond(Expr, Line), precond_cause_of(precond(Expr, Line), Cause, Loc)), TotalCauses),
    sort(TotalCauses, UniqueCauses), %without duplicates, in a fixed order
    rank_precond_causes(UniqueCauses, RankedCauses),
    (member((Expr, Line, Cause, CauseLoc), RankedCauses), cause_loc(Cause, CauseLoc, Loc)
    ; findall((X, L), (member((_, _, X, L0), RankedCauses), cause_loc(X, L0, L)), Shown), added_path_cond(Shown, Cause, Loc), Expr = Cause, Line = Loc).

% --- Failure point: where the argument or the state is rejected. ---
%precond(Expr, Line) - the failure point Expr at Line.
precond(Expr, Line) :- failure_point(Expr, Line, _).

%failure_point(Expr, Line, Form) - the check which rejected an argument or a state.
%Form is one of the following.
%throw - a throw statement in the code base at the top frame (e.g., if (m < 0) throw new IAE(...)).
%call - a call in the code base to a method which made the check: a library method
%       (e.g., Integer.parseInt(s), new Color(r, g, b), guava Preconditions.checkState(b)),
%       or an exception helper of the code base (e.g., Validate.notEmpty(s)).
%stmt - the statement at the top frame, when the exception is not created there (e.g., throw e).
failure_point(Expr, Line, Form) :-
    test_failure(F, _, _), trace(T0, F, _, _, F, _),
    point_frame(T0, F, T, Form0),
    trace(T, Callee, _, TraceLine, F, target),
    point_at(Form0, Callee, F, TraceLine, Expr, Line, Form).

%point_frame(T, F, P, Form) - from the top frame T, the frame P where the check is made or called.
%Library frames and exception helpers are skipped: the check is attributed to their caller.
point_frame(T, F, T, throw) :- trace(T, _, M, _, F, target), \+ exception_helper(M), !.
point_frame(T, F, P, call) :- trace(T1, T, _, _, F, _), caller_point_frame(T1, F, P).
caller_point_frame(T, F, T) :- trace(T, _, M, _, F, target), \+ exception_helper(M), !.
caller_point_frame(T, F, P) :- trace(T1, T, _, _, F, _), caller_point_frame(T1, F, P).

point_at(throw, _, _, TraceLine, S, Line, throw) :- throw_stmt_at(TraceLine, S, Line), !.
point_at(throw, _, _, TraceLine, S, line(C, Start), stmt) :-
    access_node(TraceLine, S), stmt(S, _, _, _, range(C, _, _, Start, _)), !.
%A helper of the code base creating the exception, called in a throw statement (e.g., throw error(msg)).
point_at(call, Callee, F, TraceLine, S, Line, throw) :-
    trace(Callee, _, _, _, F, target),
    throw_stmt_at(TraceLine, S, Line), !.
point_at(call, _, _, TraceLine, MI, Line, call) :-
    findall((MI, Line), (called_at_trace_line(TraceLine, Method, Line), method_invoc(MI, Method, Line)), MIs),
    MIs \== [], !,
    remove_duplicates(MIs, Unique),
    member((MI, Line), Unique).
point_at(call, _, _, TraceLine, S, line(C, Start), stmt) :-
    access_node(TraceLine, S), stmt(S, _, _, _, range(C, _, _, Start, _)).

%The throw statement containing the line.
throw_stmt_at(line(C, N), S, line(C, Start)) :-
    stmt(S, throw_statement, _, _, range(C, _, _, Start, End)), Start =< N, N =< End, !.

%An exception helper - a method whose statements only check its parameters and throw
%(if (...) throw ..., throw ..., return of a parameter or a created exception), e.g., Validate.notEmpty(s).
%The check is the call of the helper, and the rejected values are its arguments.
exception_helper(M) :-
    find_method_body(M, Body),
    once(stmt(_, _, Body, (statements, _), _)),
    forall(stmt(S, Kind, Body, (statements, _), _), check_stmt(S, Kind)),
    once((stmt(T, throw_statement, _, _, _), stmt_in(T, Body))),
    uses_param(M).

%A method without a parameter use that only throws (e.g., an unsupported operation) is not a helper:
%the throw itself is the failure point.
uses_param(M) :-
    method(M, range(C, _, _, Start, End)),
    once((name(N, _, _, _, range(C, _, _, L, _), _), Start =< L, L =< End, name_ref(N, param))).

check_stmt(_, throw_statement).
check_stmt(S, if_statement) :- \+ stmt(_, _, S, else_statement, _), then_throws(S).
check_stmt(S, return_statement) :-
    expr(E, _, S, expression, _, _) -> (name_ref(E, param) ; expr(E, class_instance_creation, _, _, _, _)) ; true.

then_throws(If) :- stmt(T, throw_statement, If, then_statement, _), T \== If, !.
then_throws(If) :- block(B, _, If, then_statement, _),
    forall(stmt(S, Kind, B, (statements, _), _), check_stmt(S, Kind)),
    once(stmt(_, throw_statement, B, (statements, _), _)).

stmt_in(S, Block) :- stmt(S, _, Block, _, _), !.
stmt_in(S, Block) :- (stmt(S, _, P, _, _) ; block(S, _, P, _, _)), P \== S, stmt_in(P, Block).

%point_cond(Expr, Line, Cond, CondLoc) - a condition deciding the throw directly (the check).
%A null check is also a check (e.g., if (buffer == null) throw new IllegalStateException(...)).
point_cond(Expr, Line, Cond, CondLoc) :-
    failure_point(Expr, Line, Form), Form \== call,
    access_node(Line, Node),
    control_dep(Node, CondNode, _), CondNode \== Node,
    node_cond(CondNode, Cond, CondLoc).

%branch_cond(Expr, Line, Cond, CondLoc) - a condition deciding the throw indirectly, in the same method
%(e.g., the conditions of the previous branches of if-else-if, or of the early exits before the throw).
branch_cond(Expr, Line, Cond, line(C, Start)) :-
    failure_point(Expr, Line, Form), Form \== call,
    access_node(Line, Node),
    ctrl_ancestor(Node, CondNode, _), \+ control_dep(Node, CondNode, _),
    node_cond(CondNode, Cond, line(C, Start)),
    \+ null_check(Cond).

node_cond(CondNode, Cond, line(C, Start)) :-
    (stmt(CondNode, _, _, _, _) ->
        expr(Cond, _, CondNode, expression, range(C, _, _, Start, _), _)
    ;   Cond = CondNode, expr(Cond, _, _, _, range(C, _, _, Start, _), _)).

%Variables (local variables, parameters, fields) in an expression.
expr_var(Expr, V) :- is_var(Expr), V = Expr.
expr_var(Expr, V) :- name_in(Expr, V), is_var(V).

%The message argument of the exception created at a throw statement.
message_arg(S, Arg) :-
    expr(Cr, class_instance_creation, S, expression, _, _),
    argument(Arg, 1, Cr).

% --- Hooks of the shared backtracking and ranking rules (backtrack-rules.pl). ---
%The values rejected at the failure point: variables in the check (and in the message),
%or the arguments and the receiver of a checked call.
slice_start(Expr, Line, (V, CondLoc)) :-
    point_cond(Expr, Line, Cond, CondLoc), deciding_part(Cond, CondLoc, Part), expr_var(Part, V).
%Calls in the check: their return values decide the throw (e.g., if (isInAlphabet(pad)) throw ...).
slice_start(Expr, Line, (MI, CallLoc)) :-
    point_cond(Expr, Line, Cond, CondLoc), deciding_part(Cond, CondLoc, Part), call_within(Part, MI), method_invoc(MI, _, CallLoc).
slice_start(Expr, Line, (V, Line)) :-
    failure_point(Expr, Line, Form), Form \== call,
    message_arg(Expr, Arg), expr_var(Arg, V).
slice_start(Expr, Line, (X, Line)) :-
    failure_point(Expr, Line, call),
    (argument(Arg, _, Expr), (X = Arg ; expr_var(Arg, X), X \== Arg)
    ; ref(X, Expr, Line), X \== Expr).

%deciding_part(Cond, Loc, Part) - the parts of a check which decided its result: with observed values, the operands of
%&& and || with the value of the check; otherwise the whole check.
deciding_part(Cond, Loc, Part) :-
    undecisive_operand(Cond, Loc, _), !,
    logical_operand(Cond, Part), \+ logical_operand(Part, _), \+ undecisive_operand(Cond, Loc, Part),
    \+ (undecisive_operand(Cond, Loc, O), logical_operand(O, Part)).
deciding_part(Cond, _, Cond).

%The check itself: the conditions deciding the throw, the checked call and its arguments.
failure_op(Expr, Line, Cond) :- point_cond(Expr, Line, Cond, _).
failure_op(Expr, Line, Expr) :- failure_point(Expr, Line, call).
failure_op(Expr, Line, Arg) :- failure_point(Expr, Line, call), argument(Arg, _, Expr).

%Variables used by the check, at the CFG node of the check.
point_use(Expr, Line, V, Node) :-
    failure_point(Expr, Line, Form), Form \== call,
    access_node(Line, TNode), control_dep(TNode, Node, _), Node \== TNode,
    node_cond(Node, Cond, _), expr_var(Cond, V).
point_use(Expr, Line, V, Node) :-
    failure_point(Expr, Line, call),
    access_node(Line, Node), argument(Arg, _, Expr), expr_var(Arg, V).

%Conditions deciding the throw indirectly are one step farther than the check.
cause_distance_candidate(Expr, Line, Cause, _, 2) :- branch_cond(Expr, Line, Cause, _).

% --- Causes: where the rejected value or state was made, or should have been blocked. ---
%Direct - the failure point (the throw statement or the checked call).
precond_cause_of(precond(Expr, Line), Expr, Line).
%Check - the conditions deciding the throw, which can be too strict or wrong.
precond_cause_of(precond(Expr, Line), Cond, CondLoc) :- point_cond(Expr, Line, Cond, CondLoc).
%Checked call - the arguments of a call to a method making the check.
precond_cause_of(precond(Expr, Line), Arg, Line) :- failure_point(Expr, Line, call), argument(Arg, _, Expr).
%Branch - conditions deciding the throw indirectly, where a case can be missing
%(e.g., if (p == A) ... else if (p == B) ... else throw, missing p == C).
precond_cause_of(precond(Expr, Line), Cond, CondLoc) :- branch_cond(Expr, Line, Cond, CondLoc).
%Incomplete validation - an earlier early-exit validation of a rejected value, which misses a case.
precond_cause_of(precond(Expr, Line), If, line(C, End)) :- range_validation(Expr, Line, If, C, End).
%Origin/Transfer - expressions which provide or compute the rejected values,
%across assignments, parameters (callers in stack traces), return values and arithmetic.
precond_cause_of(precond(Expr, Line), Cause, Loc) :-
    slice_start(Expr, Line, Start),
    (Start = (Cause, Loc) ; value_source(Start, (Cause, Loc))).
%Source check - conditions in another method checking a value source of a rejected value.
precond_cause_of(precond(Expr, Line), Cond, CondLoc) :- source_bound_check(Expr, Line, Cond, CondLoc, _).
%State write - a rejected field (state) written by a method called earlier on a trace frame.
precond_cause_of(precond(Expr, Line), Write, WriteLoc) :- field_state_write(Expr, Line, Write, WriteLoc, _).
%Caller guard - a condition deciding the call to the failing method in a caller on stack traces.
precond_cause_of(precond(_, Line), Cond, CondLoc) :- caller_guard(Line, Cond, CondLoc, _).
%Caller - when a rejected value is a field (the state of the object), the call of the failing method
%in a caller on stack traces (the object is not ready for the call).
precond_cause_of(precond(Expr, Line), Caller, CallLine) :-
    once((slice_start(Expr, Line, (V, _)), name_ref(V, field))),
    caller_invocation(Line, Caller, CallLine).

%Object origin - when a rejected value is, or comes from, a field (the state of the object), where the object
%comes from: the receiver in the nearest caller which is not a call on this, and its value sources (e.g., the creation).
precond_cause_of(precond(Expr, Line), Source, Loc) :-
    once((slice_start(Expr, Line, S), (S = (V, _) ; value_source(S, (V, _))), name_ref(V, field))),
    receiver_source(Line, Source, Loc).

% --- Ranking (see rule-specification.md). ---
%Candidates are ordered by the dependence distance from the check (cause_distance/2, backtrack-rules.pl),
%and by the standard order of the candidates (a fixed order for ties).
%An argument made in the call of the failing method comes first (made_in_call/1).
rank_precond_causes(Total, Ranked) :-
    exclude(precond_filter_cond, Total, Filtered),
    add_distance_keys(Filtered, 0, Keyed),
    msort(Keyed, Sorted),
    pairs_values(Sorted, Ranked).

add_distance_keys([], _, []).
add_distance_keys([C|Rest], Pos, [(Dist-Pos)-C|KeyedRest]) :-
    precond_distance(C, Dist),
    Pos1 is Pos+1,
    add_distance_keys(Rest, Pos1, KeyedRest).

%Design by contract: the check only rejects a wrong argument. If the caller made the argument in the call itself,
%the caller made the wrong value, so the argument comes before the check.
precond_distance(C, -1) :- made_in_call(C), !.
precond_distance(C, Dist) :- cause_distance(C, Dist).

%made_in_call(Cause) - a rejected parameter gets a literal or a computed value in the call of the failing method
%(e.g., createCopy(0, size() - 1)). A caller which only passes a variable on (e.g., parse(buffer)) did not make the value.
made_in_call((Expr, Line, Cause, Loc)) :-
    find_method(Method, Line), \+ find_method(Method, Loc),
    slice_start(Expr, Line, (V, L)), name_ref(V, param), value_step((V, L), (Cause, Loc)),
    \+ passed_on(Cause), !.
passed_on(E) :- name(E, _, _, _, _, _), !.
passed_on(E) :-
    expr(E, Kind, _, _, _, _), memberchk(Kind, [parenthesized_expression, cast_expression]),
    (expr(Sub, _, E, expression, _, _) ; name(Sub, _, E, expression, _, _)), Sub \== E,
    passed_on(Sub), !.

precond_filter_cond((_, _, _, Loc)) :- from_test(Loc), !.
precond_filter_cond((_, _, _, Loc)) :- find_method(Method, Loc), arg_passing_method(Method), !.

call_within(E, E) :- method_invoc(E, _, _).
call_within(E, MI) :- expr(Sub, _, E, _, _, _), call_within(Sub, MI).

%Generate simple, direct messages for FL results.
explain_precond((X, L, Cause, Code, Loc), Explanation) :-
    format(atom(Explanation), 'Rejection(~q at ~q) might be caused by ~q (~q) at ~q.', [X, L, Cause, Code, Loc]).

%Values followed by the rules, and the line of the failing method (path_depth/1).
tracked_value(X) :- precond(E, L), slice_start(E, L, S), (S = (X, _) ; value_source(S, (X, _))).
failing_line(L) :- test_failure(F, _, _), trace(T0, F, _, _, F, _), point_frame(T0, F, T, _), trace(T, _, _, L, F, target), !.
