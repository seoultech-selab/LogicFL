:- style_check(-discontiguous).

%Backtracking from a failure point and ranking by blocking points, shared by fault kinds
%(includes the common rules: stack traces, value transfer, code facts, utilities).
:- include('backtrack-rules.pl').

%Tabled to reuse results while ranking candidates (tables are cleared for each query).
:- table failure_point/3, observed_type/1, expr_type/2, flow_producer/4, type_origin/2, producer_cond/5.

% *** Rules for identifying causes of type errors of objects (fault.kind=cast). ***
% ClassCastException (an object is cast to a type it does not have) and ArrayStoreException
% (an object is stored in an array whose component type it does not have).
% The rules start from the cast (or the store), and backtrack the object to where it was created
% with the wrong type, or where it should have been checked. They use facts from source code
% and stack traces. The runtime type of the object is known only with the values observed by DynamicAnalyzer,
% which are not required.
find_cast_cause(Expr, Line, Cause, Loc) :-
    abolish_all_tables,
    findall((Expr, Line, Cause, Loc), (failure_point(Expr, Line, _), cast_cause_of(Expr, Line, Cause, Loc)), TotalCauses),
    sort(TotalCauses, UniqueCauses), %without duplicates, in a fixed order
    rank_cast_causes(UniqueCauses, RankedCauses),
    (member((Expr, Line, Cause, CauseLoc), RankedCauses), cause_loc(Cause, CauseLoc, Loc)
    ; findall((X, L), (member((_, _, X, L0), RankedCauses), cause_loc(X, L0, L)), Shown), added_path_cond(Shown, Cause, Loc), Expr = Cause, Line = Loc).

% --- The type of the object. ---
%observed_type(type(Simple, Dims)) - the runtime type of the object which is cast or stored, observed by DynamicAnalyzer.
observed_type(Type) :-
    failure_point(Expr, Line, Form), object_at(Form, Expr, Line, Object),
    type_val(Object, Name, Line), type_of_name(Name, Type).
object_at(implicit, Expr, _, Expr).
object_at(Form, Expr, Line, Object) :- memberchk(Form, [cast, store]), assign(Expr, Object, Line).

%type_of_name(Name, type(Simple, Dims)) - a type from a binary name, e.g., [Ljava.lang.String; is type('String', 1),
%com.x.Outer$Inner is type('Inner', 0), java.lang.Object[] is type('Object', 1).
type_of_name(Name, type(Simple, Dims)) :-
    string_codes(Name, Cs0),
    leading_brackets(Cs0, D0, Cs1),
    (D0 > 0 -> array_element(Cs1, Cs2) ; Cs2 = Cs1),
    trailing_dims(Cs2, D1, Cs3),
    Dims is D0 + D1,
    string_codes(Full, Cs3),
    simple_type_name(Full, Simple).
leading_brackets([0'[|Cs], D, Rest) :- !, leading_brackets(Cs, D0, Rest), D is D0 + 1.
leading_brackets(Cs, 0, Cs).
array_element([0'L|Cs], E) :- append(E, [0';], Cs), !.
array_element([C], E) :- primitive_code(C, P), !, atom_codes(P, E).
array_element(Cs, Cs).
primitive_code(0'I, int). primitive_code(0'J, long). primitive_code(0'D, double). primitive_code(0'F, float).
primitive_code(0'Z, boolean). primitive_code(0'B, byte). primitive_code(0'C, char). primitive_code(0'S, short).
trailing_dims(Cs, D, Rest) :- append(Cs0, `[]`, Cs), !, trailing_dims(Cs0, D0, Rest), D is D0 + 1.
trailing_dims(Cs, 0, Cs).

%The simple name of a qualified (or nested) type name, as an atom.
simple_type_name(Full, Simple) :-
    split_string(Full, ".$", "", Parts), last(Parts, S), S \== "",
    atom_string(Simple, S).

% --- Types of expressions in code (from the code of expressions). ---
%expr_type(Expr, type(Simple, Dims)) - the type of the object an expression creates or converts to:
%a cast, a class instance creation (not an anonymous class), an array creation, or a literal (a boxed value).
%A literal in a cast has the type of the cast. Number literals are Integer or Double (suffixes are not kept in facts).
expr_type(E, T) :- expr(E, cast_expression, _, _, _, Code), atom_string(Code, S),
    sub_string(S, 0, 1, _, "("), type_text_end(S, End), End > 1,
    L is End - 1, sub_string(S, 1, L, _, TypeText), type_of_text(TypeText, T).
expr_type(E, T) :- expr(E, class_instance_creation, _, _, _, Code), atom_string(Code, S),
    \+ sub_string(S, _, _, _, "{"),
    string_concat("new ", Rest, S), sub_string(Rest, B, _, _, "("), !,
    sub_string(Rest, 0, B, _, TypeText), type_of_text(TypeText, T).
expr_type(E, T) :- expr(E, array_creation, _, _, _, Code), atom_string(Code, S),
    string_concat("new ", Rest, S), type_of_text(Rest, T).
expr_type(E, type(Simple, 0)) :- literal(E, Kind, P, _, _, V), \+ expr(P, cast_expression, _, _, _, _),
    literal_type(Kind, V, Simple).
literal_type(string_literal, _, 'String').
literal_type(character_literal, _, 'Character').
literal_type(boolean_literal, _, 'Boolean').
literal_type(number_literal, V, 'Integer') :- integer(V).
literal_type(number_literal, V, 'Double') :- float(V).

%The end of the type of a cast: the position of the closing parenthesis.
type_text_end(S, End) :- string_codes(S, [_|Cs]), paren_end(Cs, 1, 0, End).
paren_end([0')|_], I, 0, I) :- !.
paren_end([0'(|Cs], I, D, End) :- !, I1 is I + 1, D1 is D + 1, paren_end(Cs, I1, D1, End).
paren_end([0')|Cs], I, D, End) :- !, I1 is I + 1, D1 is D - 1, paren_end(Cs, I1, D1, End).
paren_end([_|Cs], I, D, End) :- I1 is I + 1, paren_end(Cs, I1, D, End).

%type_of_text(Text, type(Simple, Dims)) - a type written in code, e.g., Map.Entry<K,V>[] is type('Entry', 1),
%Object[n + 1][] is type('Object', 2).
type_of_text(Text, type(Simple, Dims)) :-
    string_codes(Text, Cs0), strip_nested(Cs0, 0'<, 0'>, Cs1), dims_of(Cs1, Dims, Cs2),
    string_codes(S0, Cs2), normalize_space(string(S), S0), S \== "",
    split_string(S, " ", "", [Full|_]), simple_type_name(Full, Simple).
strip_nested([], _, _, []).
strip_nested([O|Cs], O, C, Rest) :- !, skip_nested(Cs, O, C, 1, Cs1), strip_nested(Cs1, O, C, Rest).
strip_nested([X|Cs], O, C, [X|Rest]) :- strip_nested(Cs, O, C, Rest).
skip_nested(Cs, _, _, 0, Cs) :- !.
skip_nested([O|Cs], O, C, D, Rest) :- !, D1 is D + 1, skip_nested(Cs, O, C, D1, Rest).
skip_nested([C|Cs], O, C, D, Rest) :- !, D1 is D - 1, skip_nested(Cs, O, C, D1, Rest).
skip_nested([_|Cs], O, C, D, Rest) :- skip_nested(Cs, O, C, D, Rest).
skip_nested([], _, _, _, []).
%Dimensions: the number of [ ... ] after the type name (sizes and initializers are dropped).
dims_of(Cs, Dims, Name) :-
    (once(append(Name, [0'[|After], Cs)) -> count_brackets([0'[|After], Dims) ; Name = Cs, Dims = 0).
count_brackets(Cs, N) :- count_brackets(Cs, 0, 0, N).
count_brackets([], _, N, N).
count_brackets([0'[|Cs], 0, N0, N) :- !, N1 is N0 + 1, count_brackets(Cs, 1, N1, N).
count_brackets([0'[|Cs], D, N0, N) :- !, D1 is D + 1, count_brackets(Cs, D1, N0, N).
count_brackets([0']|Cs], D, N0, N) :- !, D1 is D - 1, count_brackets(Cs, D1, N0, N).
count_brackets([0'{|_], 0, N, N) :- !.
count_brackets([_|Cs], D, N0, N) :- count_brackets(Cs, D, N0, N).

%The type denoted by a type literal, e.g., Object.class.
denoted_type(E, T) :- expr(E, type_literal, _, _, _, Code), atom_string(Code, S),
    string_concat(TypeText, ".class", S), type_of_text(TypeText, T).

%The created object (or the boxed value) has the observed type.
%A type literal of the component type gives an array type, when it is used to create an array reflectively.
produces_type(C, T) :- expr_type(C, T), \+ expr(C, cast_expression, _, _, _, _).
produces_type(C, type(S, D)) :- denoted_type(C, type(S, D0)), (D =:= D0 ; D =:= D0 + 1).

array_store_failure :- exception(_, E), sub_atom(E, _, _, 0, 'ArrayStoreException'), !.

% --- Failure point: where the object is cast, or stored in an array. ---
%failure_point(Expr, Line, Form) - Form is one of the following.
%cast - a cast expression at the top frame in the code base (e.g., (Comparable) value).
%store - an array store at the top frame (ArrayStoreException), e.g., out[i] = value.
%call - a call in the code base to a library method which made the cast or the store
%       (e.g., type.cast(object), System.arraycopy(src, 0, dest, 0, n)).
%implicit - a call whose result is cast implicitly, when the top frame has neither a cast nor a store
%       (e.g., String s = list.get(0), a generic method returning T).
failure_point(Expr, Line, Form) :-
    test_failure(F, _, _), trace(T0, F, _, _, F, _),
    (trace(T0, _, _, TraceLine, F, target) ->
        point_in_frame(TraceLine, Expr, Line, Form)
    ;   caller_target_frame(T0, F, T), trace(T, _, _, TraceLine, F, target),
        called_at_trace_line(TraceLine, Method, Line), method_invoc(Expr, Method, Line), Form = call).

caller_target_frame(T, F, P) :- trace(T1, T, _, _, F, Kind),
    (Kind == target -> P = T1 ; caller_target_frame(T1, F, P)).

point_in_frame(TraceLine, Expr, Line, Form) :-
    findall((E, L, Fm), frame_point(TraceLine, E, L, Fm), Points),
    (member((_, _, Fm0), Points), Fm0 \== implicit ->
        member((Expr, Line, Form), Points), Form \== implicit
    ;   member((Expr, Line, Form), Points)).

frame_point(TraceLine, Expr, Line, cast) :-
    \+ array_store_failure,
    code_line(TraceLine, Line), cast_at(Expr, Line).
frame_point(TraceLine, Expr, Line, store) :-
    array_store_failure,
    code_line(TraceLine, Line),
    array_access(Expr, _, _, Line), assign(Expr, _, Line).
frame_point(TraceLine, Expr, Line, implicit) :-
    code_line(TraceLine, Line), method_invoc(Expr, _, Line).

%A cast of null cannot fail (e.g., (String[]) null as an argument).
cast_at(E, line(C, N)) :- expr(E, cast_expression, _, _, range(C, _, _, N, _), _),
    \+ (assign(E, Sub, _), literal(Sub, null)).

% --- Hooks of the shared backtracking and ranking rules (backtrack-rules.pl). ---
%The object which is cast or stored, and the array receiving it.
slice_start(Expr, Line, (Sub, Line)) :- failure_point(Expr, Line, cast), assign(Expr, Sub, Line), Sub \== Expr.
slice_start(Expr, Line, (X, Line)) :- failure_point(Expr, Line, store),
    (array_access(Expr, X, _, Line) ; assign(Expr, X, Line), X \== Expr).
slice_start(Expr, Line, (X, Line)) :- failure_point(Expr, Line, call),
    (argument(X, _, Expr) ; ref(X, Expr, Line), X \== Expr).
slice_start(Expr, Line, (Expr, Line)) :- failure_point(Expr, Line, implicit).

%The cast (or the store) itself, and the object: the exception says that this object does not have the type.
failure_op(Expr, Line, Expr) :- failure_point(Expr, Line, _).
failure_op(Expr, Line, Object) :- slice_start(Expr, Line, (Object, Line)).

%wrong_object(Expr, Line, Object) - the object which does not have the type. As the null expression comes before
%its dereference, the object (distance 0) comes before the cast, the store or the call (distance 1).
wrong_object(Expr, Line, Object) :- failure_point(Expr, Line, cast), slice_start(Expr, Line, (Object, Line)).
wrong_object(Expr, Line, Object) :- failure_point(Expr, Line, store), assign(Expr, Object, Line), Object \== Expr.
wrong_object(Expr, Line, Object) :- failure_point(Expr, Line, call),
    (array_store_failure -> argument(Object, 1, Expr) ; argument(Object, _, Expr)).
wrong_object(Expr, Line, Expr) :- failure_point(Expr, Line, implicit).

%Variables used by the cast (or the store), at its CFG node.
point_use(Expr, Line, V, Node) :-
    failure_point(Expr, Line, _), access_node(Line, Node),
    slice_start(Expr, Line, (X, _)), (is_var(X), V = X ; name_in(X, V), is_var(V)).

%Kind-specific steps of value transfer: objects reach a cast through fields, containers and
%methods which have returned before the failure (not on stack traces).
%A field assigned anywhere in the code base (the object can be registered by another method).
kind_value_step((Field, _), (E, L)) :-
    name_ref(Field, field), assign(Field, E, L), E \== Field.
%A parameter of a method which is not on stack traces: the arguments of its calls.
kind_value_step((Param, _), (Arg, L)) :-
    param(Param, N, Method), \+ trace_method(Method),
    method_invoc(MI, Method, L), argument(Arg, N, MI).
%An element read from a container (a library method, e.g., map.get(key)): the elements put into the same container.
kind_value_step((MI, L), (Val, L2)) :-
    method_invoc(MI, M, L), \+ return(_, M, _),
    name_ref(M, method, Name, _), container_reader(Name),
    ref(Recv, MI, L), root_base(Recv, Base), is_var(Base),
    method_invoc(MI2, M2, L2), MI2 \== MI,
    name_ref(M2, method, Name2, _), container_inserter(Name2),
    ref(Recv2, MI2, L2), root_base(Recv2, Base),
    arg_count(MI2, Arity), argument(Val, Arity, MI2).
%An array created reflectively (e.g., Array.newInstance(type, n)): the component type.
kind_value_step((MI, L), (T, L)) :-
    method_invoc(MI, M, L), \+ return(_, M, _),
    name_ref(M, method, newInstance, _), argument(T, 1, MI).

%Knowledge about JDK containers: methods reading an element, and methods inserting one (the last argument).
container_reader(Name) :- memberchk(Name, ['get', 'getOrDefault', 'remove', 'poll', 'peek', 'pop', 'element',
    'getFirst', 'getLast', 'pollFirst', 'pollLast', 'peekFirst', 'peekLast', 'removeFirst', 'removeLast',
    'firstElement', 'lastElement', 'elementAt', 'next', 'previous', 'take']).
container_inserter(Name) :- memberchk(Name, ['put', 'putIfAbsent', 'add', 'addFirst', 'addLast', 'offer',
    'offerFirst', 'offerLast', 'push', 'set', 'addElement']).

% --- Causes: where the object got its wrong type, or should have been checked. ---
%Direct - the cast (or the store) itself, which can be wrong or unguarded.
cast_cause_of(Expr, Line, Expr, Line).
%Guard - conditions deciding the cast, which can test a wrong type or miss a case.
cast_cause_of(_, Line, Cond, CondLoc) :- controlling_cond(Line, Cond, CondLoc).
cast_cause_of(_, Line, Cond, CondLoc) :- guard_of(Line, Cond, CondLoc).
%Origin/Transfer - expressions providing the object (or the array), across assignments, parameters,
%return values, fields and containers.
cast_cause_of(Expr, Line, Cause, Loc) :-
    slice_start(Expr, Line, Start),
    (Start = (Cause, Loc) ; value_source(Start, (Cause, Loc))).
%Type origin - a creation of an object of the observed type in the code base, which is not connected
%to the cast by the value transfer above (e.g., through reflection or an interface).
cast_cause_of(_, _, Cause, Loc) :- type_origin(Cause, Loc).
%Selection - conditions deciding whether an origin of the observed type is executed
%(e.g., a dispatch creating an object by a requested type misses a case).
cast_cause_of(Expr, Line, Cond, CondLoc) :- selecting_cond(Expr, Line, Cond, CondLoc).

%flow_producer(Expr, Line, Cause, Loc) - a value source producing an object of the observed type.
flow_producer(Expr, Line, Cause, Loc) :-
    observed_type(T),
    slice_start(Expr, Line, Start),
    (Start = (Cause, Loc) ; value_source(Start, (Cause, Loc))),
    produces_type(Cause, T).

%Creations of the observed type (not literals, which are too common), outside test code.
type_origin(Cause, line(C, N)) :-
    observed_type(T),
    (expr(Cause, Kind, _, _, range(C, _, _, N, _), _), memberchk(Kind, [class_instance_creation, array_creation]),
     expr_type(Cause, T)
    ; expr(Cause, type_literal, _, _, range(C, _, _, N, _), _), produces_type(Cause, T), T = type(_, D), D > 0),
    \+ from_test(line(C, N)),
    \+ (failure_point(E, L, _), flow_producer(E, L, Cause, _)).

%Conditions controlling a producer of the observed type in its method; for a producer in an anonymous class,
%also the conditions controlling the creation of the anonymous class.
%selecting_cond(Expr, Line, Cond, CondLoc) - for a producer connected by value transfer or a type origin.
selecting_cond(Expr, Line, Cond, CondLoc) :- producer_cond(Expr, Line, flow, Cond, CondLoc).
selecting_cond(Expr, Line, Cond, CondLoc) :- producer_cond(Expr, Line, origin, Cond, CondLoc).

producer_cond(Expr, Line, How, Cond, CondLoc) :-
    (How = flow, flow_producer(Expr, Line, _, PLoc) ; How = origin, failure_point(Expr, Line, _), type_origin(_, PLoc)),
    \+ from_test(PLoc),
    (L = PLoc ; enclosing_anonymous(PLoc, L)),
    (controlling_cond(L, Cond, CondLoc)
    ; access_node(L, Node), ctrl_ancestor(Node, CondNode, _), \+ control_dep(Node, CondNode, _),
      node_cond(CondNode, Cond, CondLoc), \+ null_check(Cond)).

enclosing_anonymous(line(C, N), line(C, S)) :-
    expr(A, class_instance_creation, _, _, range(C, _, _, S, E), Code), S < N, N =< E,
    sub_atom(Code, _, _, _, '{'), \+ (expr(A2, class_instance_creation, _, _, range(C, _, _, S2, E2), Code2),
        A2 \== A, S < S2, S2 < N, N =< E2, sub_atom(Code2, _, _, _, '{')).

node_cond(CondNode, Cond, line(C, Start)) :-
    (stmt(CondNode, _, _, _, _) ->
        expr(Cond, _, CondNode, expression, range(C, _, _, Start, _), _)
    ;   Cond = CondNode, expr(Cond, _, _, _, range(C, _, _, Start, _), _)).

%Distances of the kind-specific causes (type origins found without value transfer are farther).
cause_distance_candidate(_, _, Cause, Loc, 4) :- type_origin(Cause, Loc).
cause_distance_candidate(Expr, Line, Cause, Loc, 4) :- selecting_cond(Expr, Line, Cause, Loc).

% --- Ranking (the principle shared with other fault kinds, backtrack-rules.pl). ---
rank_cast_causes(Total, Ranked) :-
    exclude(cast_filter_cond, Total, Filtered),
    add_rank_keys(Filtered, 0, Keyed),
    msort(Keyed, Sorted),
    pairs_values(Sorted, Ranked).

cast_filter_cond((_, _, _, Loc)) :- from_test(Loc), !.
cast_filter_cond((_, _, Cause, _)) :- impossible_object(Cause), !.
cast_filter_cond((_, _, _, Loc)) :- find_method(Method, Loc), arg_passing_method(Method), !.

%impossible_object(Literal) - an object never changes its type, so null (a cast of null does not fail) and a literal
%which cannot give an object of the observed type are not where the object comes from.
%Not for array stores, where indexes and lengths are also on the path.
impossible_object(Cause) :- \+ array_store_failure, null_literal(Cause), !.
impossible_object(Cause) :- \+ array_store_failure, literal(Cause, Kind, _, _, _, V), literal_type(Kind, V, _),
    observed_type(_), \+ (observed_type(T), can_be_type(Kind, V, T)).
can_be_type(string_literal, _, type('String', 0)).
can_be_type(boolean_literal, _, type('Boolean', 0)).
can_be_type(character_literal, _, type('Character', 0)).
can_be_type(number_literal, V, type(T, 0)) :- number(V), memberchk(T, ['Double', 'Float']).
can_be_type(number_literal, V, type(T, 0)) :- integer(V), memberchk(T, ['Integer', 'Long', 'Short', 'Byte', 'Character']).

%Evidence tiers, from the strongest.
%1 - failure evidence: for ArrayStoreException, the creation of the array which rejects the store.
%2 - code evidence: the cast has no type check on its path, a type check on its path tests another type than the cast,
%    or a condition decides whether an object of the observed type which reaches the failure point is created.
%3 - conditions selecting an origin of the observed type which is not connected by value transfer.
%4 - no evidence other than being on the propagation path.
%The creation of an object with its own type is no evidence: it can be right for the other uses of the object.
evidence_patterns([
    [array_creator],
    [unguarded_cast, mismatched_type_check, producer_selection],
    [origin_selection]]).

%The array receiving the store is created (with its component type) at the cause.
array_creator((Expr, Line, Cause, Loc)) :-
    array_store_failure,
    failure_point(Expr, Line, Form), memberchk(Form, [store, call]),
    store_array(Expr, Line, Arr),
    (Arr = (Cause, Loc) ; value_source(Arr, (Cause, Loc))),
    (expr(Cause, array_creation, _, _, _, _) ;
     method_invoc(Cause, M, _), name_ref(M, method, newInstance, _)), !.

store_array(Expr, Line, (Arr, Line)) :- failure_point(Expr, Line, store), array_access(Expr, Arr, _, Line).
store_array(Expr, Line, (Arr, Line)) :- failure_point(Expr, Line, call), argument(Arr, 3, Expr).

%A cast without a type check (instanceof, isInstance, getClass) on the cast object in the conditions deciding it.
unguarded_cast((Expr, Line, Object, _)) :-
    failure_point(Expr, Line, cast), wrong_object(Expr, Line, Object),
    \+ (cast_check(Line, Check), checks_cast_object(Expr, Line, Check)), !.

%A type check on the cast object which tests another type than the cast.
mismatched_type_check((Expr, Line, Cause, _)) :-
    failure_point(Expr, Line, cast),
    cast_check_cond(Line, Cause, Check), checks_cast_object(Expr, Line, Check),
    expr(Check, instanceof_expression, _, _, _, Code), atom_string(Code, S),
    sub_string(S, _, _, A, " instanceof "), sub_string(S, _, A, 0, TypeText),
    type_of_text(TypeText, T), expr_type(Expr, T2), T \== T2, !.

cast_check(Line, Check) :- cast_check_cond(Line, _, Check).
cast_check_cond(Line, Cond, Check) :-
    (controlling_cond(Line, Cond, _) ; guard_of(Line, Cond, _) ; cast_in_cond(Line, Cond)),
    type_check_in(Cond, Check).
%A cast inside a condition, after a check in the same condition (e.g., x instanceof T && ((T) x).ok()).
cast_in_cond(line(C, N), Cond) :- expr(Cond, _, S, expression, range(C, _, _, St, E), _),
    stmt(S, Kind, _, _, _), memberchk(Kind, [if_statement, while_statement]), St =< N, N =< E.

type_check_in(E, E) :- expr(E, instanceof_expression, _, _, _, _).
type_check_in(E, E) :- method_invoc(E, M, _), name_ref(M, method, Name, _),
    memberchk(Name, ['isInstance', 'isAssignableFrom', 'getClass']).
type_check_in(E, C) :- expr(Sub, _, E, _, _, _), type_check_in(Sub, C).

%The check tests the cast object, or a variable it comes from.
checks_cast_object(Expr, Line, Check) :-
    slice_start(Expr, Line, (X, _)),
    (base_name(X, V) ; name_in(X, V)), is_var(V),
    name_in(Check, V), !.

producer_selection((Expr, Line, Cause, Loc)) :- producer_cond(Expr, Line, flow, Cause, Loc), !.
origin_selection((Expr, Line, Cause, Loc)) :- producer_cond(Expr, Line, origin, Cause, Loc), !.

%Generate simple, direct messages for FL results.
explain_cast((X, L, Cause, Code, Loc), Explanation) :-
    format(atom(Explanation), 'Type error(~q at ~q) might be caused by ~q (~q) at ~q.', [X, L, Cause, Code, Loc]).

%Values followed by the rules, and the line of the failing method (path_depth/1).
tracked_value(X) :- failure_point(E, L, _), slice_start(E, L, S), (S = (X, _) ; value_source(S, (X, _))).
failing_line(_) :- fail.
