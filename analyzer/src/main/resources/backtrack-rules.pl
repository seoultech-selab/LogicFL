:- style_check(-discontiguous).

%Common rules (stack traces, value transfer, code facts, utilities).
:- include('common-rules.pl').

% *** Backtracking from a failure point and ranking candidates by blocking points. ***
% Shared by fault kinds whose failure point is a bad value (or state) checked at a line,
% e.g., index-related exceptions (oob-rules.pl) and explicitly thrown exceptions (precond-rules.pl).
% A fault kind defines the following hooks for a failure point (Expr, Line):
%   slice_start(Expr, Line, (X, L)) - a value X at L which the failure depends on (start of backtracking).
%   failure_op(Expr, Line, Cause) - Cause is the operation at the failure point itself (distance 0).
%   point_use(Expr, Line, Part, Node) - a variable Part used by the failing operation (or its check) at the CFG node Node,
%       for the data slice over def_use facts.
%   kind_blocking_class(Candidate, Class) - kind-specific blocking capability (optional).
%   cause_distance_candidate(Expr, Line, Cause, Loc, Dist) - kind-specific dependence distances (optional).
%   wrong_object(Expr, Line, Object) - the object which the failing operation rejects, ranked before the operation (optional).
%   kind_value_step(From, To) - kind-specific steps of value transfer, added to value_step/2 (optional).
%   evidence_patterns(Tiers) - the patterns of the evidence tiers.
:- dynamic kind_blocking_class/2.
:- dynamic cause_distance_candidate/5.
:- dynamic kind_value_step/2.
:- dynamic wrong_object/3.

%Facts converted from exceptions.
:- dynamic exception/2.
%Expression facts.
:- dynamic binop/5.
:- dynamic operand/3.
:- dynamic unary/4.

%Tabled to reuse results while ranking candidates (tables are cleared for each query).
:- table trace_override/2, slice_names/3, value_source/2, name_in/2, slice_var/3, ctrl_ancestor/3, source_steps/2,
    field_state_writes/3, state_fields/3, earlier_callees/1, callee_writes/2,
    reached_methods/2, method_calls/2, method_writes/2.

%A validation (if statement) given at its end can be fixed by adding a check after it,
%or by changing its condition: both locations are given, the end first.
cause_loc(Cause, line(C, End), Loc) :-
    stmt(Cause, if_statement, _, _, range(C, _, _, Start, End)), !,
    (Loc = line(C, End) ; Loc = line(C, Start)).
cause_loc(Cause, CauseLoc, Loc) :- statement_loc(Cause, CauseLoc, Loc).

%The location of a cause is the first line of the innermost statement containing the line,
%since a statement can span multiple lines (e.g., if (\n cond)).
statement_loc(Cause, Loc, Loc) :- block(Cause, _, _, _, _), !.
statement_loc(Cause, Loc, Loc) :- stmt(Cause, _, _, _, _), !.
statement_loc(_, line(C, N), line(C, Start)) :-
    integer(N),
    aggregate_all(min(Size, S), (stmt(_, _, _, _, range(C, _, _, S, E)), S =< N, N =< E, Size is E - S),
        min(_, Start)), !.
statement_loc(_, Loc, Loc).

%called_at_trace_line(TraceLine, Method, Line) - Method is called at Line, which matches TraceLine,
%and the next frame of the stack trace is Method.
called_at_trace_line(TraceLine, Method, Line) :-
    trace(_, Callee, _, TraceLine, Failure, _),
    code_line(TraceLine, Line),
    (trace(Callee, _, Method, _, Failure, target),
        method_invoc(_, Method, Line) ;
     trace(Callee, _, MethodName, _, Failure, non_target),
        called_method(Method, MethodName, Line)).

arg_count(MI, Arity) :- aggregate_all(count, argument(_, _, MI), Arity).

%Statically computable integer values.
static_int(Expr, Val) :- static_int(Expr, Val, 5).
static_int(Expr, Val, _) :- literal(Expr, Val), integer(Val), !.
static_int(Expr, Val, D) :- D > 0, D1 is D-1,
    unary(Expr, '-', Sub, _), static_int(Sub, V, D1), !, Val is -V.
static_int(Expr, Val, D) :- D > 0, D1 is D-1,
    binop(Expr, Op, L, R, _), memberchk(Op, ['+', '-', '*']),
    \+ operand(Expr, 3, _),
    static_int(L, VL, D1), static_int(R, VR, D1), !,
    Term =.. [Op, VL, VR], Val is Term.

%The condition of the innermost if statement whose then branch contains Line, in the same method.
guard_of(line(C, N), Cond, line(C, CondStart)) :-
    find_method(Method, line(C, N)),
    findall(Size-If, (stmt(If, if_statement, _, _, _),
        then_branch_of(If, C, Start, End), Start =< N, N =< End, Size is End - Start), Ifs),
    msort(Ifs, [_-If|_]),
    expr(Cond, _, If, expression, range(C, _, _, CondStart, _), _),
    find_method(Method, line(C, CondStart)).
then_branch_of(If, C, Start, End) :-
    (block(B, _, If, then_statement, range(C, _, _, Start, End)), B \== If ;
     stmt(S, _, If, then_statement, range(C, _, _, Start, End)), S \== If).

%Names used in an expression.
name_in(Expr, Name) :- name(Name, _, Expr, _, _, _).
name_in(Expr, Name) :- expr(Sub, _, Expr, _, _, _), name_in(Sub, Name).
falls_into(line(C, N), PrevBlock, C, End) :-
    block(_CaseBlock, _, Switch, (statements, I), range(C, _, _, S, E)),
    stmt(Switch, switch_statement, _, _, _),
    S =< N, N =< E,
    I >= 3, ICase is I - 1, IPrev is I - 2,
    stmt(_, switch_case, Switch, (statements, ICase), _),
    block(PrevBlock, _, Switch, (statements, IPrev), range(C, _, _, _, End)),
    \+ ends_with_jump(PrevBlock).
ends_with_jump(Block) :-
    aggregate_all(max(I), stmt(_, _, Block, (statements, I), _), Last),
    integer(Last),
    stmt(_, Kind, Block, (statements, Last), _),
    memberchk(Kind, [return_statement, break_statement, throw_statement, continue_statement]).

%The last if statement of the leading validations (if statements on parameters ending with return or throw).
last_validation(Method, If, C, End) :-
    find_method_body(Method, Body),
    findall(I-V, (between(0, 20, I), stmt(V, _, Body, (statements, I), _)), Stmts),
    leading_validations(Stmts, Method, Validations),
    last(Validations, If),
    stmt(If, _, _, _, range(C, _, _, _, End)).
leading_validations([_-S|Rest], Method, [S|Vs]) :-
    validation_if(S, Method), !,
    leading_validations(Rest, Method, Vs).
leading_validations(_, _, []).
validation_if(If, Method) :-
    stmt(If, if_statement, _, _, _),
    expr(Cond, _, If, expression, _, _),
    name_in(Cond, P), param(P, _, Method),
    then_jumps(If).
then_jumps(If) :- stmt(S, Kind, If, then_statement, _), S \== If,
    memberchk(Kind, [return_statement, throw_statement]), !.
then_jumps(If) :- block(B, _, If, then_statement, _), ends_with_jump(B), !.
then_jumps(If) :- stmt(Else, if_statement, If, else_statement, _), then_jumps(Else).
range_validation(Expr, Line, If, C, End) :-
    access_node(Line, Node),
    ctrl_ancestor(Node, If, false),
    stmt(If, if_statement, _, _, range(C, _, _, _, End)),
    Line = line(C, N), End < N,
    then_jumps(If),
    expr(Cond, _, If, expression, _, _),
    slice_var(Expr, Line, V),
    range_check_on(Cond, V).

controlling_cond(Line, Cond, line(C, Start)) :-
    access_node(Line, Node),
    control_dep(Node, CondNode, _), CondNode \== Node,
    (stmt(CondNode, _, _, _, _) ->
        expr(Cond, _, CondNode, expression, range(C, _, _, Start, _), _)
    ;   Cond = CondNode, expr(Cond, _, _, _, range(C, _, _, Start, _), _)),
    \+ null_check(Cond).

%A condition only checking null (e.g., x == null, x != null && y == null), which cannot decide an index.
null_check(Cond) :- binop(Cond, Op, L, R, _), memberchk(Op, ['==', '!=']), (null_literal(L) ; null_literal(R)), !.
null_check(Cond) :- binop(Cond, Op, L, R, _), memberchk(Op, ['&&', '||']), null_check(L), null_check(R).
source_bound_check(Expr, Line, Cond, CondLoc, Steps) :-
    slice_start(Expr, Line, Start),
    source_steps(Start, Pairs),
    member((Var, VarLine)-Steps, Pairs),
    is_var(Var),
    find_method(Method, VarLine), \+ find_method(Method, Line),
    binop(Cond, Op, L, R, CondLoc), memberchk(Op, ['<', '<=', '>', '>=']),
    (L == Var ; R == Var),
    find_method(Method, CondLoc).
field_state_write(Expr, Line, Write, WriteLoc, Depth) :-
    field_state_writes(Expr, Line, Writes),
    member((Write, WriteLoc, Depth), Writes).

%All writes, computed once for an access (tabled).
field_state_writes(Expr, Line, Writes) :-
    state_fields(Expr, Line, Fields),
    earlier_callees(Callees),
    findall((W, WL, D), (member(Callee-CallLoc, Callees), callee_writes(Callee, Ws),
        member((Field, W, WL, D), Ws), memberchk(Field, Fields), WL \== CallLoc), All),
    sort(All, Writes).
state_fields(Expr, Line, Fields) :- findall(F, state_field(Expr, Line, F), Fs), sort(Fs, Fields).
earlier_callees(Callees) :-
    findall(Callee-CallLoc, (earlier_call(Callee, CallLoc), \+ trace_method(Callee)), Cs), sort(Cs, Callees).

%Field writes of a method and the methods it calls (Field, Write, Loc, Depth),
%and the conditions deciding whether such a write (or a call reaching it) is executed (guarded update).
callee_writes(Method, Writes) :-
    reached_methods(Method, Reached),
    findall((F, W, L, D), (member(M-D, Reached), direct_write(M, F, W, L)), Ws),
    findall((F, Cond, CondLoc, D1), (member(M-D, Reached), update_guard(M, Reached, F, Cond, CondLoc), D1 is D + 1), Gs),
    append(Ws, Gs, All), sort(All, Writes).

%Methods (with declarations) reachable from Method by calls, with the minimum call depth (up to 4).
reached_methods(Method, Reached) :- reach_bfs([Method-0], [Method], Reached).
reach_bfs([], _, []).
reach_bfs([M-D|Queue], Seen, [M-D|Reached]) :-
    (D < 4 ->
        D1 is D + 1,
        findall(C, (method_calls(M, C), \+ memberchk(C, Seen)), Cs0), sort(Cs0, Cs),
        findall(C-D1, member(C, Cs), Next), append(Seen, Cs, Seen1), append(Queue, Next, Queue1)
    ; Queue1 = Queue, Seen1 = Seen),
    reach_bfs(Queue1, Seen1, Reached).
method_calls(Method, Callee) :-
    method_invoc(_, Callee, CallLoc), Callee \== Method,
    find_method(Method, CallLoc), find_method_decl(Callee).

%Assignments to a field, and calls changing a container field (e.g., this.keys.remove(i)).
direct_write(Method, Field, Write, line(C, N)) :-
    assign(Field, Write, line(C, N)), name_ref(Field, field),
    find_method(Method, line(C, N)).
direct_write(Method, Field, MI, Loc) :-
    method_invoc(MI, Mutator, Loc),
    ref(Field, MI, Loc), name_ref(Field, field),
    name_ref(Mutator, method, Name, _), container_mutator(Name),
    find_method(Method, Loc).

%A condition in Method controlling a write to Field, or a call to a reached method writing Field.
update_guard(Method, Reached, Field, Cond, CondLoc) :-
    (direct_write(Method, Field, _, Loc)
    ; method_invoc(_, Callee, Loc), find_method(Method, Loc), memberchk(Callee-_, Reached),
      Callee \== Method, method_writes(Callee, Field)),
    controlling_cond(Loc, Cond, CondLoc).
method_writes(Method, Field) :-
    reached_methods(Method, Reached), member(M-_, Reached), direct_write(M, Field, _, _), !.

%Fields the access depends on: the container, and fields in the value sources of the index or the container.
state_field(Expr, Line, Field) :-
    slice_start(Expr, Line, (X, _)), X \== Expr,
    root_base(X, Field), name_ref(Field, field).
state_field(Expr, Line, Field) :-
    slice_start(Expr, Line, Start),
    source_steps(Start, Pairs),
    member((Field, _)-_, Pairs), name_ref(Field, field).

%A method called in a trace frame before the line of the frame (or in the same loop).
earlier_call(Callee, line(C, N1)) :-
    trace(_, _, Method, line(C, N), _, target), integer(N),
    method_invoc(_, Callee, line(C, N1)), N1 \== N,
    reaching_line(line(C, N1), line(C, N)),
    find_method(Method, line(C, N1)).
find_method_decl(Method) :- method(Method, _), !.
caller_guard(Line, Cond, CondLoc, Depth) :-
    trace(T, _, _, TraceLine, F, target), code_line(TraceLine, Line),
    caller_frame_line(T, F, 1, CallLine, Depth),
    controlling_cond(CallLine, Cond, CondLoc).
caller_frame_line(T, F, D, CallLine, D) :-
    trace(_, T, _, TraceLine, F, target), \+ from_test(TraceLine),
    code_line(TraceLine, CallLine).
caller_frame_line(T, F, D, CallLine, Depth) :-
    D < 3, trace(T1, T, _, TraceLine, F, target), \+ from_test(TraceLine), D1 is D + 1,
    caller_frame_line(T1, F, D1, CallLine, Depth).

%Knowledge about JDK methods changing a container (collections, maps, string builders).
container_mutator(Name) :- memberchk(Name, ['add', 'addAll', 'remove', 'removeAll', 'removeIf', 'retainAll',
    'clear', 'set', 'put', 'putAll', 'append', 'insert', 'delete', 'deleteCharAt', 'replace', 'setLength',
    'setCharAt', 'addFirst', 'addLast', 'removeFirst', 'removeLast', 'push', 'pop', 'poll', 'offer']).

%Transitive control dependence (the conditions which decide whether Node is executed).
ctrl_ancestor(Node, Cond, Label) :- control_dep(Node, Cond, Label), Cond \== Node.
ctrl_ancestor(Node, Cond, Label) :- control_dep(Node, Mid, _), Mid \== Node, ctrl_ancestor(Mid, Cond, Label).

%slice_var(Expr, Line, V) - the value at the failure point (e.g., the bad index or the container) depends on a local variable
%or a parameter V, by the backward data slice over def_use facts.
slice_var(Expr, Line, V) :-
    point_use(Expr, Line, Part, Node), is_var(Part), \+ name_ref(Part, field),
    (V = Part ;
     def_use(Part, Def, Node), slice_from(Def, V, 10)).
slice_from(Def, V, _) :- def_use(V, _, Def).
slice_from(Def, V, D) :- D > 0, D1 is D - 1,
    def_use(_, Def1, Def), Def1 \== Def, slice_from(Def1, V, D1).

%A condition comparing V (or a value computed from V, such as its length) with something other than null.
range_check_on(Cond, V) :-
    (Cmp = Cond ; expr(Cmp, _, Cond, _, _, _) ; expr(P, _, Cond, _, _, _), expr(Cmp, _, P, _, _, _)),
    binop(Cmp, Op, L, R, _),
    memberchk(Op, ['<', '<=', '>', '>=', '==', '!=']),
    \+ null_literal(L), \+ null_literal(R),
    (name_in(L, V) ; L == V ; name_in(R, V) ; R == V), !.

%receiver_source(Line, Source, Loc) - where the object of the method containing Line comes from:
%the receiver of the nearest call in stack traces which is not a call on this, and its value sources
%(e.g., a variable assigned by builder.toFormatter() reaches the object creation returned by toFormatter).
%A constructor call in stack traces creates the object, so the creation is the source.
receiver_source(Line, Source, Loc) :-
    once((trace(T, _, _, TraceLine, F, target), code_line(TraceLine, Line))),
    frame_receiver(T, F, 5, Recv, CallLine),
    (Source = Recv, Loc = CallLine ; \+ expr(Recv, class_instance_creation, _, _, _, _),
     value_source((Recv, CallLine), (Source, Loc))).

frame_receiver(T, F, D, Recv, CallLine) :-
    trace(T, _, M, _, F, _), name_ref(M, method, Name, _),
    trace(T1, T, _, TraceLine1, F, target), code_line(TraceLine1, Line1),
    method_invoc(MI, M1, Line1), name_ref(M1, method, Name, _), !,
    (expr(MI, class_instance_creation, _, _, _, _) -> Recv = MI, CallLine = Line1
    ; this_call(MI) -> D > 0, D1 is D - 1, frame_receiver(T1, F, D1, Recv, CallLine)
    ; ref(Recv, MI, Line1), CallLine = Line1).

%The invocation of the method containing Line, at the caller's line in stack traces.
caller_invocation(Line, Caller, CallLine) :-
    candidate_line(TraceLine),
    code_line(TraceLine, Line),
    trace(Trace, _, Method, TraceLine, Failure, target),
    trace(_, Trace, _, CallerTraceLine, Failure, target),
    code_line(CallerTraceLine, CallLine),
    method_invoc(Caller, Method, CallLine).

%Expressions providing values to Expr, by assignments, parameters, return values and arithmetic.
value_source(Start, Source) :-
    value_sources(Start, Sources),
    member(Source, Sources).

%value_sources(Start, Sources) - value sources up to 21 steps away, each once, in the order of a depth-first
%search which lists the direct sources of an expression before visiting each of them in turn.
%Each expression is expanded at most once (the expanded set is shared by all paths), so the cost is linear
%in the sources; the order matches enumerating every acyclic path (except near the depth bound).
value_sources(Start, Sources) :-
    expand_source(Start, 20, [Start], _, [Start], Emitted),
    reverse(Emitted, [Start|Sources]).

expand_source(Curr, D, X0, X, E0, E) :-
    findall(N, value_step(Curr, N), Ns0), remove_duplicates(Ns0, Ns),
    foldl([N, Ei, Eo]>>(memberchk(N, Ei) -> Eo = Ei ; Eo = [N|Ei]), Ns, E0, E1),
    (D > 0 -> D1 is D - 1, expand_children(Ns, D1, X0, X, E1, E) ; X = X0, E = E1).

expand_children([], _, X, X, E, E).
expand_children([N|Ns], D, X0, X, E0, E) :-
    (memberchk(N, X0) -> X1 = X0, E1 = E0
    ; expand_source(N, D, [N|X0], X1, E0, E1)),
    expand_children(Ns, D, X1, X, E1, E).

%Values copied without a change: assignments, arguments, return values, and parenthesized or cast expressions
%(value_step/2 without arithmetic and without receivers of calls).
copy_step((E, L), (E1, L1)) :-
    value_step((E, L), (E1, L1)),
    \+ binop(E, _, _, _, _), \+ unary(E, _, _, _),
    \+ (method_invoc(E, _, _), ref(E1, E, _)),
    \+ (expr(E, Kind, _, _, _, _), memberchk(Kind, [postfix_expression, prefix_expression])).
copy_sources(Start, Sources) :- copy_bfs([Start], [Start], [Start|Sources]).
copy_bfs([], Seen, Seen).
copy_bfs([C|Q], Seen, All) :-
    findall(N, (copy_step(C, N), \+ memberchk(N, Seen)), Ns0), sort(Ns0, Ns),
    append(Seen, Ns, Seen1), append(Q, Ns, Q1), copy_bfs(Q1, Seen1, All).

%undecisive_operand(Cond, Loc, Operand) - an operand of && or || whose observed value differs from the value of the
%condition did not decide it (e.g., b in a || b || c, when only a is true).
undecisive_operand(Cond, Loc, Operand) :-
    bool_val(Cond, V, Loc), logical_operand(Cond, Operand), bool_val(Operand, V1, Loc), V1 \== V.
logical_operand(Cond, O) :-
    binop(Cond, Op, _, _, _), memberchk(Op, ['&&', '||']), operand(Cond, _, O0),
    (O = O0 ; logical_operand(O0, O)).

%A single step of value transfer.
%Assigned to a variable in the same method.
value_step((Name, Line), (Expr1, Line1)) :-
    is_var(Name),
    find_method(Method, Line),
    assign(Name, Expr1, Line1),
    Expr1 \== Name,
    find_method(Method, Line1),
    reaching_line(Line1, Line), reaching_def(Name, Line1, Line).

%Copied in the same expression, e.g., parenthesized or cast expressions.
value_step((Expr, Line), (Expr1, Line)) :-
    \+ is_var(Expr),
    assign(Expr, Expr1, Line),
    Expr1 \== Expr.

%Passed as an argument from a caller appeared in stack traces.
value_step((Param, _), (Arg, Line1)) :-
    param(Param, N, Method),
    method_invoc(MI, Method, Line1),
    trace_line(_, TraceLine, _),
    code_line(TraceLine, Line1),
    argument(Arg, N, MI).

%Returned from a method in the code base. A call on this can run an override in the class of
%a trace frame, since the runtime class of the object is shown by stack traces.
value_step((Expr, _), (Ret, Line1)) :-
    method_invoc(Expr, Method, _),
    dispatch_target(Expr, Method, Target),
    return(Ret, Target, Line1).


%Returned from a method in the code base which returns a value computed from the fields of its object
%(e.g., a getter, or a copy with a changed setting): the receiver of the call is a source.
value_step((Expr, _), (Recv, Line1)) :-
    method_invoc(Expr, Method, Line1),
    find_method_decl(Method),
    ref(Recv, Expr, _), \+ expr(Recv, this_expression, _, _, _, _),
    once((return(Ret, Method, _), (name_ref(Ret, field) ; name_in(Ret, F), name_ref(F, field)))).

dispatch_target(_, Method, Method).
dispatch_target(MI, Method, Target) :- this_call(MI), trace_override(Method, Target).
dispatch_target(MI, Method, Target) :- runtime_target(MI, Method, Target).

%A call without a receiver, or on this.
this_call(MI) :- \+ ref(_, MI, _), !.
this_call(MI) :- ref(R, MI, _), expr(R, this_expression, _, _, _, _), !.

%Target overrides Method (the same name and parameter types), and is declared in the class of a trace frame.
trace_override(Method, Target) :-
    name_ref(Method, method, Name, Key),
    sub_atom(Key, B, 2, _, ';.'), !, B1 is B + 2, sub_atom(Key, B1, _, 0, Sig),
    name_ref(Target, method, Name, Key2), Target \== Method,
    atom_concat(Prefix, Sig, Key2), sub_atom(Prefix, _, 2, 0, ';.'),
    find_method_decl(Target),
    method(Target, range(C, _, _, _, _)),
    once(trace(_, _, _, line(C, _), _, target)).

%Returned from a library method (no declaration in the code base) called on a receiver,
%e.g., map.get(key), list.get(i), i.intValue(); the value depends on the receiver's state.
%The receiver is a field or a local variable (an object passed by a caller is not followed,
%since its state is changed by calls rather than by the argument passing).
%An abstract or interface method (no return in the code base) is treated the same way,
%and the receiver can also be returned by a call (e.g., getParser().parseInto(...)).
value_step((Expr, Line), (Recv, Line)) :-
    method_invoc(Expr, Method, Line),
    \+ return(_, Method, _),
    ref(Recv, Expr, Line),
    (name_ref(Recv, field) ; name_ref(Recv, var), \+ param(Recv, _, _) ; method_invoc(Recv, _, _)).

%Computed by arithmetic, shift and bitwise operations (e.g., offset >> 2, hash & (size - 1)).
value_step((Expr, Line), (Operand, Line)) :-
    binop(Expr, Op, _, _, Line),
    memberchk(Op, ['+', '-', '*', '/', '%', '>>', '>>>', '<<', '&', '|', '^']),
    operand(Expr, _, Operand),
    \+ literal(Operand, _).
value_step((Expr, Line), (Operand, Line)) :-
    unary(Expr, '-', Operand, Line).

%Steps of value transfer defined by a fault kind (none for index-related and explicitly thrown exceptions).
value_step(From, To) :- kind_value_step(From, To).

%Increment and decrement (e.g., a[i++]) keep the variable as the source.
value_step((Expr, Line), (Var, Line)) :-
    expr(Expr, Kind, _, _, _, _),
    memberchk(Kind, [postfix_expression, prefix_expression]),
    name(Var, _, Expr, operand, _, _),
    is_var(Var).

%Ranking principle (blocking points of the bad value's propagation, see rule-specification.md):
%candidates are sorted by (1) the strength of evidence that the location is wrong,
%(2) whether a change at the location alone can change or stop the bad value (blocking capability),
%with state writes overwritten by later writes demoted (reach), (3) the dependence distance from
%the failure point, and (4) the standard order of the candidates (a fixed order for ties).
add_rank_keys([], _, []).
add_rank_keys([C|Rest], Pos, [(Tier-Block-Dist-Pos)-C|KeyedRest]) :-
    evidence_tier(C, Tier),
    blocking_class(C, Block),
    cause_distance(C, Dist),
    Pos1 is Pos+1,
    add_rank_keys(Rest, Pos1, KeyedRest).

%Evidence tiers, from the strongest.
%1 - failure evidence: the operation at the cause produces the observed violation (only with observed values).
%2 - code evidence: the code relates the index to the bound of something else, or the check is stale.
%3 - an existing check on the path of the bad value lets it pass (incomplete validation or guard),
%    or the bad value (or the state) enters the failing method from a caller which does not check it:
%    the callee's implicit precondition is violated, and the caller is responsible (design by contract).
%4 - no evidence other than being on the propagation path.
%There is no order among the patterns of the same tier.
evidence_tier(C, Tier) :-
    evidence_patterns(Tiers),
    nth1(Tier, Tiers, Patterns),
    member(P, Patterns), call(P, C), !.
evidence_tier(_, 4).

%Blocking capability: 1 if a change at the cause alone can change or stop the bad value, 2 otherwise.
%1 - the access itself, an expression computing a value (arithmetic, a call result, a literal, a length,
%    an array creation), a field write or a cursor movement whose effect reaches the failure,
%    and a condition testing a variable in the slice of the bad value (index side or container side).
%2 - a plain copy (a variable read, a parenthesized or cast expression), a field write overwritten by
%    a later write before the failure, and a condition testing nothing in the slice (only deciding the path).
%A call to the next method in stack traces is a path to the failure (a caller can avoid or change it), hence 1.
blocking_class((Expr, Line, Cause, _), 1) :-
    failure_op(Expr, Line, Cause), !.
blocking_class((Expr, Line, Cause, Loc), Class) :-
    field_state_write(Expr, Line, Cause, Loc, _), !,
    (overwritten_write(Expr, Line, Cause, Loc) -> Class = 2 ; Class = 1).
blocking_class(C, Class) :- kind_blocking_class(C, Class), !.
blocking_class((Expr, Line, Cause, _), Class) :-
    condition_of(Cause, Cond), !,
    slice_names(Expr, Line, Names),
    ((name_in(Cond, N), memberchk(N, Names)) -> Class = 1 ; Class = 2).
blocking_class((_, _, Cause, _), 2) :- is_var(Cause), !.
blocking_class((_, _, Cause, _), 2) :-
    expr(Cause, Kind, _, _, _, _), memberchk(Kind, [parenthesized_expression, cast_expression]), !.
blocking_class(_, 1).

%The condition of a cause which is a condition, or an if statement (the end of a validation).
condition_of(Cause, Cause) :- binop(Cause, Op, _, _, _),
    memberchk(Op, ['<', '<=', '>', '>=', '==', '!=', '&&', '||']), !.
condition_of(Cause, Cause) :- expr(Cause, _, Stmt, expression, _, _),
    stmt(Stmt, Kind, _, _, _), memberchk(Kind, [if_statement, while_statement, do_statement, for_statement]), !.
condition_of(Cause, Cond) :- stmt(Cause, if_statement, _, _, _), expr(Cond, _, Cause, expression, _, _), !.

%Names (local variables, parameters, fields) in the slice of the bad value: the bad index, the container,
%the names in their value sources, variables they depend on (def_use), and fields they depend on.
slice_names(Expr, Line, Names) :-
    findall(N, slice_name(Expr, Line, N), Ns), sort(Ns, Names).
slice_name(Expr, Line, N) :-
    slice_start(Expr, Line, Start),
    Start = (S, _),
    (X = S ; source_steps(Start, Pairs), member((X, _)-_, Pairs)),
    (is_var(X), N = X ; name_in(X, N)).
slice_name(Expr, Line, N) :- slice_var(Expr, Line, N).
slice_name(Expr, Line, N) :- state_field(Expr, Line, N).

%The receivers of calls along stack traces carry the object whose state the failing method uses
%(e.g., doc in doc.child(0), when child() accesses its own children list).
slice_name(_, _, N) :-
    trace(T, _, Method, _, F, target), trace(_, T, _, CallerLine, F, target),
    code_line(CallerLine, CallLine), method_invoc(MI, Method, CallLine),
    ref(Recv, MI, CallLine), base_name(Recv, N), is_var(N).

%A field write (or its guard) reached by a call made before the failure is overwritten,
%if every call reaching it is followed by a call assigning the same field (reaching definitions).
overwritten_write(Expr, Line, W, WL) :-
    \+ (write_via_call(Expr, Line, F, W, WL, CL), call_order(CL, K),
        \+ (write_via_call(Expr, Line, F, W2, WL2, CL2), W2 \== W, assign(F, W2, WL2),
            call_order(CL2, K2), K2 > K)).
write_via_call(Expr, Line, F, W, WL, CallLoc) :-
    state_fields(Expr, Line, Fields),
    earlier_callees(Callees),
    member(Callee-CallLoc, Callees), callee_writes(Callee, Ws),
    member((F, W, WL, _), Ws), memberchk(F, Fields), WL \== CallLoc.

%The execution order of a call made in a trace frame: frames farther from the failure run earlier,
%and calls in the same frame run in the order of lines.
call_order(line(C, N1), Key) :-
    aggregate_all(max(K), (trace(T, _, Method, line(C, _), _, target), find_method(Method, line(C, N1)),
        frame_depth(T, D), K is -D * 1000000 + N1), Key),
    integer(Key).
frame_depth(T, D) :-
    trace(T, Callee, _, _, F, _),
    (Callee == F -> D = 1 ; frame_depth(Callee, D0), D is D0 + 1).

%cause_distance((Expr, Line, Cause, Loc), Dist) - the number of dependence steps from the bad index
%(or the accessed container) to the cause.
%0: the bad index or the container itself. N: a value source N steps away (value_step/2).
%Conditions controlling the access or comparing the index are one step away (control dependence).
%Other causes (e.g., the end of a validation, a caller) are farther, at 3.
%If the kind gives the rejected object (wrong_object/3), it is at 0, and the operation and its other parts are at 1.
cause_distance((Expr, Line, Cause, _), Dist) :- wrong_object(Expr, Line, _), failure_op(Expr, Line, Cause), !,
    (wrong_object(Expr, Line, Cause) -> Dist = 0 ; Dist = 1).
cause_distance((Expr, _, Expr, _), 0) :- !.
cause_distance((Expr, Line, Cause, Loc), Dist) :-
    aggregate_all(min(D), cause_distance_candidate(Expr, Line, Cause, Loc, D), Dist),
    integer(Dist), !.
cause_distance(_, 3).

%source_steps(Start, Pairs) - value sources of Start with the minimum number of steps (Source-Steps).
source_steps(Start, Pairs) :-
    steps_bfs([Start-0], [Start], 21, [], All),
    msort(All, Pairs).

%Breadth-first search over value_step/2: the minimum number of steps (up to MaxSteps) of each source.
steps_bfs([], _, _, Acc, Acc).
steps_bfs([Curr-K|Queue], Seen, Max, Acc, All) :-
    (K < Max ->
        K1 is K + 1,
        findall(N, (value_step(Curr, N), \+ memberchk(N, Seen)), Ns0), remove_duplicates(Ns0, Ns),
        append(Seen, Ns, Seen1),
        findall(N-K1, member(N, Ns), Next),
        append(Queue, Next, Queue1), append(Acc, Next, Acc1)
    ; Queue1 = Queue, Seen1 = Seen, Acc1 = Acc),
    steps_bfs(Queue1, Seen1, Max, Acc1, All).

integer_literal(Expr) :- literal(Expr, Val), integer(Val).

%Methods in stack traces.
trace_method(Method) :- trace(_, _, Method, _, _, target).

%The base of an expression, following local variables assigned from another expression
%(e.g., hashArea for hashArea.length, where hashArea = _hashArea, is _hashArea).
root_base(Expr, Base) :- root_base(Expr, Base, 3).
root_base(Expr, Base, D) :-
    base_name(Expr, B0),
    (D > 0, is_var(B0), \+ name_ref(B0, field), \+ name_ref(B0, param),
     assign(B0, X, _), X \== B0, D1 is D - 1, root_base(X, Base, D1) -> true ; Base = B0).

%The variable (or field) an expression is based on, e.g., list for list.size(), args for args.length.
%At most 10 steps are followed, since references and assignments can form a cycle in facts.
base_name(Expr, Base) :- base_name(Expr, Base, 10).
base_name(Expr, Expr, _) :- is_var(Expr), !.
base_name(Expr, Base, D) :- D > 0, ref(Recv, Expr, _), Recv \== Expr, !, D1 is D - 1, base_name(Recv, Base, D1).
base_name(Expr, Base, D) :- D > 0, assign(Expr, Sub, _), Sub \== Expr, !, D1 is D - 1, base_name(Sub, Base, D1).
base_name(Expr, Expr, _).
invoc_of(Expr, MethodNames) :-
    method_invoc(Expr, Method, _),
    name_ref(Method, method, MethodName, _),
    memberchk(MethodName, MethodNames).

%Dependence distances shared by fault kinds.
cause_distance_candidate(Expr, Line, Cause, _, 0) :- failure_op(Expr, Line, Cause).
cause_distance_candidate(Expr, Line, Cause, Loc, D) :-
    slice_start(Expr, Line, Start), source_steps(Start, Pairs), memberchk((Cause, Loc)-D, Pairs).
cause_distance_candidate(Expr, Line, Cause, Loc, D) :- source_bound_check(Expr, Line, Cause, Loc, S), D is S + 1.
cause_distance_candidate(_, Line, Cause, Loc, D) :- caller_guard(Line, Cause, Loc, Depth), D is Depth + 1.
cause_distance_candidate(Expr, Line, Cause, Loc, D) :- field_state_write(Expr, Line, Cause, Loc, Depth), D is Depth + 2.
cause_distance_candidate(_, Line, Cause, _, 1) :- controlling_cond(Line, Cause, _).
cause_distance_candidate(_, Line, Cause, _, 1) :- guard_of(Line, Cause, _).
