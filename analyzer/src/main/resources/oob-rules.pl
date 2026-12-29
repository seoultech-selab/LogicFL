:- style_check(-discontiguous).

%Backtracking from a failure point and ranking by blocking points, shared by fault kinds
%(includes the common rules: stack traces, value transfer, code facts, utilities).
:- include('backtrack-rules.pl').

%Index-related code facts.
:- dynamic array_access/4.
:- dynamic array_creation/3.

%Tabled to reuse results while ranking candidates (tables are cleared for each query).
:- table bound_check/4, index_var/3, observed_index/1, observed_length/1.

% *** Rules for identifying causes of index-related exceptions. ***
% IndexOutOfBoundsException (incl. ArrayIndexOutOfBoundsException, StringIndexOutOfBoundsException)
% and NegativeArraySizeException.
% These rules use facts from source code and stack traces. The bad index and the length are known
% only with the values observed by DynamicAnalyzer, which are not required.
find_oob_cause(Expr, Line, Cause, Loc) :-
    abolish_all_tables,
    findall((Expr, Line, Cause, Loc), (oob(Expr, Line), oob_cause_of(oob(Expr, Line), Cause, Loc)), TotalCauses),
    sort(TotalCauses, UniqueCauses), %without duplicates, in a fixed order
    rank_oob_causes(UniqueCauses, RankedCauses),
    (member((Expr, Line, Cause, CauseLoc), RankedCauses), cause_loc(Cause, CauseLoc, Loc)
    ; findall((X, L), (member((_, _, X, L0), RankedCauses), cause_loc(X, L0, L)), Shown), added_path_cond(Shown, Cause, Loc), Expr = Cause, Line = Loc).



%Rules to identify the bad index (or array size) expression.
%Line is the line of code facts, which can differ from the trace line for an expression spanning lines.
oob(Expr, Line) :- candidate_line(TraceLine), find_bad_index(Expr, TraceLine, Line).

%Explicit throw - an index exception thrown by a throw statement of the code base at the top frame
%(e.g., if (!valid) throw new IndexOutOfBoundsException(...)) starts from the created exception.
%Its causes are the conditions deciding the throw and the value sources of their variables.
oob(Expr, Line) :- explicit_index_throw(Expr, Line).

%The trace can report any line of a throw statement spanning multiple lines (it depends on the compiler).
explicit_index_throw(Expr, line(C, Start)) :-
    test_failure(Failure, _, _), exception(Failure, Exc),
    trace(_, Failure, _, line(C, N), Failure, target),
    stmt(S, throw_statement, _, _, range(C, _, _, Start, End)), Start =< N, N =< End,
    expr(Expr, class_instance_creation, S, expression, _, Code),
    atomic_list_concat(Parts, '.', Exc), last(Parts, Simple),
    atom_concat('new ', Simple, Prefix), string_concat(Prefix, Rest, Code),
    sub_string(Rest, 0, 1, _, "(").

find_bad_index(Expr, TraceLine, Line) :-
    findall((Expr, Line), (index_at(Expr, _, TraceLine, Line, _), \+ inconsistent_index(Expr)), Candidates0),
    %With observed values, the indices which were valid are excluded (unless all of them were).
    findall((E, L), (member((E, L), Candidates0), \+ valid_index(E, TraceLine, L)), Invalid),
    (Invalid == [] -> Candidates = Candidates0 ; Candidates = Invalid),
    remove_duplicates(Candidates, BadIndices),
    member((Expr, Line), BadIndices).

%index_used(Index, Container, Line, How) - Index is used to access Container at Line, for a failure.
index_used(Index, Container, Line, How) :-
    candidate_line(TraceLine),
    index_at(Index, Container, TraceLine, Line, How).

%index_at(Index, Container, TraceLine, Line, How) - Index is used to access Container at Line,
%which matches TraceLine of a stack trace.
%Accessing an array directly in the code base.
index_at(Index, Array, TraceLine, Line, array_access) :-
    \+ negative_size_failure,
    code_line(TraceLine, Line),
    array_access(_, Array, Index, Line).
%Passing an index to a method in stack traces (e.g., String.charAt(), List.get()).
index_at(Index, Container, TraceLine, Line, method_arg) :-
    \+ negative_size_failure,
    called_at_trace_line(TraceLine, Method, Line),
    method_invoc(MI, Method, Line),
    name_ref(Method, method, MethodName, _),
    arg_count(MI, Arity),
    index_param(MethodName, Arity, N, Role),
    argument(Index, N, MI),
    container_of(Role, MI, Line, Container).
%Reading at the current position of a buffer (cursor access, e.g., ByteBuf.readInt(), ByteBuffer.get()),
%where the position is the implicit index: the invocation is the bad index and the receiver is the container.
index_at(MI, Recv, TraceLine, Line, cursor_access) :-
    \+ negative_size_failure,
    called_at_trace_line(TraceLine, Method, Line),
    method_invoc(MI, Method, Line),
    \+ find_method_decl(Method),
    name_ref(Method, method, Name, _),
    arg_count(MI, Arity), cursor_access(Name, Arity),
    ref(Recv, MI, Line), is_var(Recv).
%Creating an array with a negative size.
index_at(Dim, none, TraceLine, Line, array_creation) :-
    negative_size_failure,
    code_line(TraceLine, Line),
    array_creation(_, Dim, Line).




container_of(receiver, MI, Line, Container) :- ref(Container, MI, Line), !.
container_of(receiver, _, _, none).
container_of(arg(K), MI, _, Container) :- argument(Container, K, MI), !.


%index_param(MethodName, Arity, ArgIndex, Container) - knowledge about JDK methods taking indices.
%Container is the receiver, or arg(K) for the K-th argument (e.g., static Character.codePointAt(seq, index)).
index_param('charAt', 1, 1, receiver).
index_param('codePointAt', 1, 1, receiver).
index_param('codePointAt', 2, 2, arg(1)).
index_param('codePointAt', 3, 2, arg(1)).
index_param('codePointBefore', 1, 1, receiver).
index_param('codePointBefore', 2, 2, arg(1)).
index_param('substring', _, 1, receiver).
index_param('substring', 2, 2, receiver).
index_param('subSequence', 2, 1, receiver).
index_param('subSequence', 2, 2, receiver).
index_param('get', 1, 1, receiver).
index_param('set', 2, 1, receiver).
index_param('remove', 1, 1, receiver).
index_param('add', 2, 1, receiver).
index_param('addAll', 2, 1, receiver).
index_param('subList', 2, 1, receiver).
index_param('subList', 2, 2, receiver).
index_param('listIterator', 1, 1, receiver).
index_param('deleteCharAt', 1, 1, receiver).
index_param('setCharAt', 2, 1, receiver).
index_param('insert', _, 1, receiver).
index_param('delete', 2, 1, receiver).
index_param('delete', 2, 2, receiver).
index_param('replace', 3, 1, receiver).
index_param('replace', 3, 2, receiver).
index_param('getChars', 4, 1, receiver).
index_param('getChars', 4, 2, receiver).
index_param('getChars', 4, 4, arg(3)).
index_param('append', 3, 2, arg(1)).
index_param('append', 3, 3, arg(1)).
index_param('valueOf', 3, 2, arg(1)).
index_param('valueOf', 3, 3, arg(1)).
index_param('copyValueOf', 3, 2, arg(1)).
index_param('copyValueOf', 3, 3, arg(1)).
index_param('arraycopy', 5, 2, arg(1)).
index_param('arraycopy', 5, 4, arg(3)).
index_param('arraycopy', 5, 5, arg(1)).
index_param('copyOfRange', 3, 2, arg(1)).
index_param('copyOfRange', 3, 3, arg(1)).
index_param('fill', 4, 2, arg(1)).
index_param('fill', 4, 3, arg(1)).
%Constructors, e.g., new String(char[] value, int offset, int count).
index_param('String', 3, 2, arg(1)).
index_param('String', 3, 3, arg(1)).

%An index is inconsistent if its value can be computed statically,
%but it differs from all observed bad indices.
inconsistent_index(Expr) :-
    observed_index(_),
    static_int(Expr, Val),
    \+ observed_index(Val).

%valid_index(Expr, TraceLine, Line) - the observed value of the index is in the range of the container.
valid_index(Expr, TraceLine, Line) :-
    int_val(Expr, _, Line), \+ index_out_of_range(Expr, TraceLine, Line, _, _),
    index_at(Expr, Container, TraceLine, Line, _), length_val(Container, _, Line), !.

%The end of a range can be equal to the length, but the index of an element cannot.
index_out_of_range(Expr, TraceLine, Line, I, Length) :-
    int_val(Expr, I, Line), index_at(Expr, Container, TraceLine, Line, How),
    (length_val(Container, Length, Line) -> true ; Length = unknown),
    (I < 0 -> true ; integer(Length), (element_access(Expr, How) -> I >= Length ; I > Length)).
element_access(_, array_access).
element_access(Expr, method_arg) :-
    argument(Expr, _, MI), method_invoc(MI, M, _), name_ref(M, method, Name, _), arg_count(MI, Arity),
    memberchk(Name/Arity, [charAt/1, codePointAt/1, get/1, set/2, remove/1, deleteCharAt/1, setCharAt/2]).

%The bad index, and the length of the container accessed with it, observed by DynamicAnalyzer.
observed_index(Index) :- candidate_line(TraceLine), index_out_of_range(_, TraceLine, _, Index, _).
observed_length(Length) :-
    candidate_line(TraceLine), index_at(Expr, Container, TraceLine, Line, _),
    \+ valid_index(Expr, TraceLine, Line), length_val(Container, Length, Line).
negative_size_failure :- exception(_, 'java.lang.NegativeArraySizeException').


%Rules to identify the cause and location from the given bad index.
%Direct - the bad index itself.
oob_cause_of(oob(Expr, Line), Cause, Loc) :-
    Cause = Expr, Loc = Line.
%Origin/Transfer - expressions which provide or compute the value of the bad index.
oob_cause_of(oob(Expr, Line), Cause, Loc) :-
    value_source((Expr, Line), (Cause, Loc)).
%Bound check - conditions comparing the bad index variable.
oob_cause_of(oob(Expr, Line), Cause, Loc) :-
    bound_check(Expr, Line, Cause, Loc).
%Container - the accessed container which can be too short (or empty), and its sources.
oob_cause_of(oob(Expr, Line), Cause, Loc) :-
    index_used(Expr, Container, Line, _),
    Container \== none,
    (Cause = Container, Loc = Line ;
        value_source((Container, Line), (Cause, Loc))).

%Guard - the condition of the if statement which encloses the access (or the line giving a constant index).
%The condition can check something else than the index (e.g., if (m instanceof X) { a[k] }).
oob_cause_of(oob(Expr, Line), Cond, CondLine) :-
    guarded_line(Expr, Line, GuardedLine),
    guard_of(GuardedLine, Cond, CondLine).

guarded_line(_, Line, Line).
guarded_line(Expr, Line, LitLine) :-
    value_source((Expr, Line), (Lit, LitLine)),
    integer_literal(Lit).




%Bound source - expressions providing the bound compared with the bad index, or with a value it comes from
%(e.g., cols in for (k = 0; k < cols * rows; k++)). The comparison can be in another method on the path of the value
%(e.g., len = buf.length - n; for (i = s; i < len; i++) ... return i;, where the returned i becomes the bad index).
oob_cause_of(oob(Expr, Line), Cause, Loc) :-
    index_bound(Expr, Line, Bound, BoundLine),
    (Cause = Bound, Loc = BoundLine ;
        value_source((Bound, BoundLine), (Cause, Loc))).

index_bound(Expr, Line, Bound, BoundLine) :-
    (Var = Expr, VarLine = Line ; value_source((Expr, Line), (Var, VarLine))),
    is_var(Var),
    find_method(Method, VarLine),
    binop(Cond, Op, L, R, BoundLine),
    memberchk(Op, ['<', '<=', '>', '>=']),
    (L == Var, Bound = R ; R == Var, Bound = L),
    find_method(Method, BoundLine),
    \+ index_var(Expr, Line, Bound),
    \+ literal(Bound, _).

%Fall-through - the access is in a switch case reached from the previous case without break or return,
%and the end of the previous case is the cause (e.g., a missing return in case 3 runs the code of case 4).
oob_cause_of(oob(_, Line), PrevBlock, line(C, End)) :-
    falls_into(Line, PrevBlock, C, End).



%Parameter validation - the index or the container comes from a parameter, which is validated by
%if statements at the beginning of the method; the end of the validations can miss a case
%(e.g., if (s == null) return null; if (s.length() == 0) throw ...; <missing check> ... s.charAt(0)).
oob_cause_of(oob(Expr, Line), If, line(C, End)) :-
    param_based_access(Expr, Line, Method),
    last_validation(Method, If, C, End).

param_based_access(Expr, Line, Method) :-
    find_method(Method, Line),
    (index_var(Expr, Line, P) ;
     index_used(Expr, Container, Line, _),
        (base_name(Container, P) ; value_source((Container, Line), (X, _)), base_name(X, P))),
    param(P, _, Method), !.





%Rules using dependence facts (control_dep/3, def_use/3).
%Range validation - the access passed an early-exit if statement (then branch returns or throws),
%whose condition checks the range (or length) of a variable the bad index or the container depends on.
%The validation exists but misses a case, and a missing check belongs right after it
%(e.g., if (count > max) return ...; <missing: if (count < 1) return ...> new String(buf, start, count)).
oob_cause_of(oob(Expr, Line), If, line(C, End)) :-
    range_validation(Expr, Line, If, C, End).



%Controlling condition (dependence facts) - a condition deciding whether the access is executed,
%on any branch (e.g., the else branch of if (index >= 0 && ...), a loop condition, a switch).
%Explicit throw - value sources of the variables in a condition deciding the throw.
oob_cause_of(oob(Expr, Line), Source, SourceLoc) :-
    throw_cond_source(Expr, Line, Source, SourceLoc, _).

throw_cond_source(Expr, Line, Source, SourceLoc, Steps) :-
    explicit_index_throw(Expr, Line),
    controlling_cond(Line, Cond, CondLoc),
    expr(Cond, _, _, _, range(C, P, L, _, _), _), E is P + L,
    findall(V, (name(V, _, _, _, range(C, P1, _, _, _), _), P =< P1, P1 < E, is_var(V)), Vs0), sort(Vs0, Vs),
    member(V, Vs),
    source_steps((V, CondLoc), Pairs),
    member((Source, SourceLoc)-Steps, Pairs).

oob_cause_of(oob(_, Line), Cond, CondLoc) :-
    controlling_cond(Line, Cond, CondLoc).



%Source bound check - when a value source of the bad index (or the container) is in another method
%(e.g., returned by a callee), conditions in that method comparing the source variable
%(e.g., an overflow check of the returned offset, if (_spilloverEnd >= hashArea.length)).
oob_cause_of(oob(Expr, Line), Cond, CondLoc) :-
    source_bound_check(Expr, Line, Cond, CondLoc, _).


%Field state - when the accessed container or a value source of the bad index is a field,
%the field can be changed before the failure by a method called earlier on a trace frame
%(including the test method), and the cause is the write in that method (or a method it calls).
%Writes are assignments to the field and calls changing a container field (container_mutator/1).
%e.g., base64.setInitialBuffer(b, ...) sets buffer before base64.encode(...) accesses buffer[pos].
oob_cause_of(oob(Expr, Line), Write, WriteLoc) :-
    field_state_write(Expr, Line, Write, WriteLoc, _).














%Knowledge about relative buffer operations, reading (or skipping) at the current position
%and moving it (java.nio buffers, Netty ByteBuf, readers): read*, skip*, and get* without an index.
cursor_access(Name, _) :- sub_atom(Name, 0, _, _, read) ; sub_atom(Name, 0, _, _, skip).
cursor_access(Name, 0) :- sub_atom(Name, 0, _, _, get).

%Cursor movement - for a cursor access, earlier cursor accesses on the same buffer move its position,
%in the same method (or the same loop) and in callers on stack traces passing the buffer.
oob_cause_of(oob(Expr, Line), Move, MoveLoc) :-
    cursor_move(Expr, Line, Move, MoveLoc, _).

cursor_move(Expr, Line, Move, MoveLoc, Depth) :-
    index_used(Expr, Recv, Line, cursor_access),
    cursor_scope((Recv, Line), (Var, VarLine), 0, Depth),
    find_method(Method, VarLine),
    ref(Var, Move, MoveLoc), Move \== Expr, MoveLoc \== VarLine,
    method_invoc(Move, M, MoveLoc), \+ find_method_decl(M),
    name_ref(M, method, Name, _), arg_count(Move, Arity), cursor_access(Name, Arity),
    find_method(Method, MoveLoc),
    reaching_line(MoveLoc, VarLine).

%The buffer variable at the access, and the arguments passing it in callers on stack traces.
cursor_scope(Start, Start, D, D).
cursor_scope((Var, _), Scope, D, Depth) :-
    D < 3, D1 is D + 1,
    param(Var, N, Method),
    trace(T, _, Method, _, F, target), trace(_, T, _, TraceLine, F, target),
    code_line(TraceLine, CallLine),
    method_invoc(MI, Method, CallLine), argument(Arg, N, MI), is_var(Arg),
    cursor_scope((Arg, CallLine), Scope, D1, Depth).

%Caller guard - a condition deciding the call to the next frame in a caller on stack traces
%(the failing method should not have been called, or called in another way).
oob_cause_of(oob(_, Line), Cond, CondLoc) :-
    caller_guard(Line, Cond, CondLoc, _).









%Caller - when the bad index (or the container) is a field, the object state is not valid
%for calling the method, and the caller in stack traces can miss a check (e.g., isEmpty()).
oob_cause_of(oob(Expr, Line), Caller, CallLine) :-
    state_dependent_access(Expr, Line),
    caller_invocation(Line, Caller, CallLine).

state_dependent_access(Expr, Line) :-
    (Var = Expr ; value_source((Expr, Line), (Var, _))),
    name_ref(Var, field), !.





%Conditions in the same method which compare the bad index variable (e.g., loop conditions).
bound_check(Expr, Line, Cond, Loc) :-
    (Var = Expr ; value_source((Expr, Line), (Var, _))),
    is_var(Var),
    find_method(Method, Line),
    binop(Cond, Op, L, R, Loc),
    memberchk(Op, ['<', '<=', '>', '>=']),
    (L == Var ; R == Var),
    find_method(Method, Loc).

%Hooks of the shared backtracking and ranking rules (backtrack-rules.pl) for index-related failures.
%The values at the failure point: the bad index and the accessed container.
slice_start(Expr, Line, (Expr, Line)).
slice_start(Expr, Line, (Container, Line)) :- index_used(Expr, Container, Line, _), Container \== none.
%The operation at the failure point: the bad index and the accessed container.
failure_op(Expr, _, Expr).
failure_op(Expr, Line, Container) :- index_used(Expr, Container, Line, _).
%Parts of the access at the failure point, used at the CFG node of the access.
point_use(_, Line, Part, Node) :- access_node(Line, Node), access_part(Line, Part).
%A cursor movement changes the implicit index of a cursor access.
kind_blocking_class((Expr, Line, Cause, Loc), 1) :- cursor_move(Expr, Line, Cause, Loc, _).

%Rules to rank identified causes and locations.
rank_oob_causes(Total, Ranked) :-
    exclude(oob_filter_cond, Total, Filtered),
    add_rank_keys(Filtered, 0, Keyed),
    msort(Keyed, Sorted),
    pairs_values(Sorted, Ranked).



evidence_patterns([
    [off_by_one_bound, inclusive_length_bound, length_as_index, plus_one_index,
     negative_arithmetic,
     literal_index_on_empty, guarded_literal_on_empty],
    [mismatched_length_bound, mismatched_source_bound, creation_size_mismatch,
     stale_length_check, constant_index_on_created],
    [unchecked_bound, incomplete_range_validation, insufficient_guard, case_fall_through, caller_argument, field_state_caller]]).









cause_distance_candidate(Expr, Line, Cause, Loc, 1) :- bound_check(Expr, Line, Cause, Loc).
cause_distance_candidate(Expr, Line, Cause, Loc, D) :- throw_cond_source(Expr, Line, Cause, Loc, S), D is S + 1.
cause_distance_candidate(Expr, Line, Cause, Loc, D) :- cursor_move(Expr, Line, Cause, Loc, Depth), D is Depth + 2.


oob_filter_cond((_, _, _, Loc)) :- from_test(Loc), !.
oob_filter_cond((_, _, _, Loc)) :- find_method(Method, Loc), arg_passing_method(Method), !.
oob_filter_cond((_, _, Cause, _)) :- literal(Cause, _), \+ integer_literal(Cause), !.


%The index reached the length, and the cause is a condition allowing it (e.g., i <= a.length),
%which compares the bad index with the length of the accessed container (accessed_length/4).
%A condition only deciding a call in a caller (caller_guard/4) does not bound the index.
off_by_one_bound((Expr, Line, Cause, _)) :-
    index_equals_length,
    binop(Cause, Op, L, R, Loc),
    (Op == '<=', Index = L, Bound = R ; Op == '>=', Index = R, Bound = L),
    index_var(Expr, Line, Index),
    accessed_length(Expr, Line, Bound, Loc),
    \+ only_caller_guard(Expr, Line, Cause), !.

only_caller_guard(Expr, Line, Cause) :-
    caller_guard(Line, Cause, _, _),
    \+ controlling_cond(Line, Cause, _), \+ bound_check(Expr, Line, Cause, _).
%A bound check allows the index to reach the length of the accessed container (e.g., i <= max, where max = a.length),
%when the length is not observed.
inclusive_length_bound((Expr, Line, Cause, _)) :-
    \+ observed_length(_),
    binop(Cause, Op, L, R, _),
    (Op == '<=', Index = L, Bound = R ; Op == '>=', Index = R, Bound = L),
    index_var(Expr, Line, Index),
    bound_check(Expr, Line, Cause, Loc),
    accessed_length(Expr, Line, Bound, Loc), !.

%Index is the bad index variable or a variable providing its value.
index_var(Expr, _, Expr) :- is_var(Expr).
index_var(Expr, Line, Var) :- value_source((Expr, Line), (Var, _)), is_var(Var).

%accessed_length(Expr, Line, Bound, Loc) - Bound at Loc is the length of the container accessed with Expr at Line.
accessed_length(Expr, Line, Bound, Loc) :-
    traced_length(Bound, Loc, LengthExpr, LengthLoc),
    index_used(Expr, Container, Line, _),
    same_container(Container, Line, LengthExpr, LengthLoc), !.

%The container of a length is the accessed one, or both are copies of the same variable
%(a parameter and its argument in a caller, a local variable and the field it is assigned from).
same_container(none, _, LengthExpr, _) :- !, method_invoc(LengthExpr, _, _), this_call(LengthExpr).
same_container(Container, Line, LengthExpr, LengthLoc) :-
    base_name(Container, Base1), base_name(LengthExpr, Base2),
    (Base1 == Base2 ;
     copy_sources((Base1, Line), S1), copy_sources((Base2, LengthLoc), S2),
     member((X, _), [(Base1, Line)|S1]), is_var(X), memberchk((X, _), [(Base2, LengthLoc)|S2])), !.

%A length, or a value copied from a length in any number of steps.
traced_length(Bound, Loc, Bound, Loc) :- length_expr(Bound).
traced_length(Bound, Loc, Value, Loc1) :-
    \+ length_expr(Bound), copy_sources((Bound, Loc), Sources),
    member((Value, Loc1), Sources), length_expr(Value).

%An empty container is accessed with a constant index given by a caller,
%under a condition intended to check the size (e.g., if (doc.childNodeSize() > 0) doc.child(0)).
guarded_literal_on_empty((Expr, Line, Cause, Loc)) :-
    observed_length(0),
    value_source((Expr, Line), (Lit, LitLine)),
    integer_literal(Lit),
    LitLine \== Line,
    guard_of(LitLine, Cause, Loc),
    argument(Lit, _, MI),
    ref(Receiver, MI, _),
    base_name(Receiver, Base),
    name_in(Cause, Base), !.

%An empty container is accessed with a constant index given by a caller (e.g., child(0)),
%and the cause is the caller which does not check the size.
literal_index_on_empty((Expr, Line, Cause, Loc)) :-
    observed_length(0),
    integer_literal(Cause),
    \+ (Cause == Expr, Loc == Line),
    \+ from_test(Loc), !.

%The index reached the length, and the cause is the length itself (e.g., s.charAt(s.length())).
length_as_index((Expr, Line, Cause, Loc)) :-
    index_equals_length,
    length_expr(Cause),
    (Cause == Expr ; value_source((Expr, Line), (Cause, Loc))), !.
%A negative index or size computed by subtraction (e.g., a[i - 1], new int[to - from]).
negative_arithmetic((_, _, Cause, _)) :-
    observed_index(I), I < 0,
    (binop(Cause, '-', _, _, _) ; unary(Cause, '-', _, _)).
%The index reached the length, and the cause adds 1 to an index.
plus_one_index((_, _, Cause, _)) :-
    index_equals_length,
    binop(Cause, '+', _, R, _), static_int(R, 1).

%A field index is accessed without local computation, and the cause is the caller.
field_state_caller((Expr, Line, Cause, Loc)) :-
    name_ref(Expr, field),
    caller_invocation(Line, Cause, Loc), !.

%The access is guarded by a condition which does not check the bad index.
insufficient_guard((Expr, Line, Cause, Loc)) :-
    guarded_line(Expr, Line, GuardedLine),
    (GuardedLine \== Line ; \+ param_index(Expr, Line)),
    guard_of(GuardedLine, Cause, Loc),
    \+ (access_part(Line, Part), name_in(Cause, Part)), !.

%Indices and containers of accesses at Line.
access_part(Line, Part) :- index_used(Index, Container, Line, _), (Part = Index ; Part = Container).
access_part(Line, Name) :- access_part_expr(Line, Expr), name_in(Expr, Name).
access_part_expr(Line, Expr) :- index_used(Index, Container, Line, _), (Expr = Index ; Expr = Container).

%A loop or bound condition compares the index with the length of another container
%(e.g., for (i = 0; i < list.size(); i++) array[i]).
mismatched_length_bound((Expr, Line, Cause, _)) :-
    binop(Cause, Op, L, R, _), memberchk(Op, ['<', '<=', '>', '>=']),
    (Bound = R ; Bound = L),
    length_expr(Bound),
    bound_check(Expr, Line, Cause, _),
    index_used(Expr, Container, Line, _),
    Container \== none,
    base_name(Bound, BoundBase),
    base_name(Container, ContainerBase),
    BoundBase \== ContainerBase, !.

%A value source of the bad index in another method (e.g., a returned offset) is checked against
%the length of another container than the accessed one
%(e.g., if (_spilloverEnd >= hashArea.length) in a callee, for _names[offset >> 2]).
mismatched_source_bound((Expr, Line, Cause, Loc)) :-
    source_bound_check(Expr, Line, Cause, Loc, _),
    find_method(Method, Loc), \+ trace_method(Method),
    binop(Cause, _, L, R, _),
    (length_expr(L), Bound = L ; length_expr(R), Bound = R),
    index_used(Expr, Container, Line, _), Container \== none,
    root_base(Bound, BoundBase), root_base(Container, ContainerBase),
    BoundBase \== ContainerBase, !.



%The accessed array is created with a size different from the bound of the index
%(e.g., out = new T[v.length]; for (row = 0; row < nRows; row++) out[row] = ...).
creation_size_mismatch((Expr, Line, Cause, _)) :-
    array_creation(Cause, Dim, _),
    index_used(Expr, Container, Line, _),
    value_source((Container, Line), (Cause, _)),
    bound_check(Expr, Line, Cond, _),
    binop(Cond, Op, L, R, _), memberchk(Op, ['<', '<=', '>', '>=']),
    (Bound = R ; Bound = L),
    \+ index_var(Expr, Line, Bound),
    base_name(Bound, BoundBase),
    base_name(Dim, DimBase),
    BoundBase \== DimBase, !.

%A constant index accesses an array created with a variable size, which can be too small
%(e.g., p = new double[len]; ... p[1]).
constant_index_on_created((Expr, Line, Cause, _)) :-
    integer_literal(Expr),
    array_creation(Cause, Dim, _),
    \+ literal(Dim, _),
    index_used(Expr, Container, Line, _),
    value_source((Container, Line), (Cause, _)), !.

%A loop condition bounds the index by a value not derived from the length of the accessed container
%(e.g., end = i + 3; while (i < end) { i++; input[i]; }).
unchecked_bound((Expr, Line, Cause, _)) :-
    bound_check(Expr, Line, Cause, CondLine),
    binop(Cause, Op, L, R, _), memberchk(Op, ['<', '<=', '>', '>=', '!=']),
    (Bound = R ; Bound = L),
    \+ index_var(Expr, Line, Bound),
    \+ literal(Bound, _),
    index_used(Expr, Container, Line, _),
    Container \== none,
    base_name(Container, ContainerBase),
    \+ (length_source(Bound, CondLine, LengthExpr), base_name(LengthExpr, ContainerBase)),
    loop_condition(Cause), !.

%Length expressions providing a value.
length_source(Expr, _, Expr) :- length_expr(Expr).
length_source(Expr, Line, LengthExpr) :-
    value_source((Expr, Line), (LengthExpr, _)), length_expr(LengthExpr).

loop_condition(Cond) :-
    expr(Cond, _, Stmt, expression, _, _),
    stmt(Stmt, Kind, _, _, _),
    memberchk(Kind, [for_statement, while_statement, do_statement]).

%The index is checked against the length of the container, but reassigned after the check
%(e.g., if (upper > s.length()) upper = s.length(); if (upper < lower) upper = lower; s.substring(0, upper)).
stale_length_check((Expr, Line, Cause, line(C, CheckNum))) :-
    bound_check(Expr, Line, Cause, line(C, CheckNum)),
    binop(Cause, _, L, R, _),
    (LengthExpr = L ; LengthExpr = R),
    length_expr(LengthExpr),
    index_used(Expr, Container, Line, _),
    base_name(Container, Base),
    base_name(LengthExpr, Base),
    index_var(Expr, Line, Var),
    Line = line(C, Num),
    assign(Var, _, line(C, AssignNum)),
    CheckNum < AssignNum, AssignNum < Num,
    find_method(Method, Line), find_method(Method, line(C, AssignNum)),
    \+ (bound_check(Expr, Line, Cond2, line(C, N2)), Cond2 \== Cause, AssignNum < N2,
        binop(Cond2, _, L2, R2, _), (length_expr(L2) ; length_expr(R2))), !.

%The access passed an early-exit validation which checks the range of a value the access depends on,
%and the cause is the end of the validation where a missing check belongs.
incomplete_range_validation((Expr, Line, Cause, _)) :-
    range_validation(Expr, Line, Cause, _, _), !.

%The access is in a switch case reached by falling through the previous case.
case_fall_through((_, Line, Cause, _)) :- falls_into(Line, Cause, _, _), !.

%The bad index is given by a parameter, and the cause is at a caller (not a test) in stack traces,
%e.g., the caller passes a wrong index or length.
caller_argument((Expr, Line, _, Loc)) :-
    param_index(Expr, Line),
    Loc \== Line,
    \+ from_test(Loc),
    trace_line(_, TraceLine, _),
    code_line(TraceLine, Loc), !.

param_index(Expr, Line) :- index_var(Expr, Line, Var), name_ref(Var, param), !.

index_equals_length :- observed_index(I), observed_length(I), !.

length_expr(Expr) :- invoc_of(Expr, ['length', 'size']).
length_expr(Expr) :- name_ref(Expr, _, Name, _), atom(Name), sub_atom(Name, _, _, 0, '.length').
length_expr(Expr) :- expr(Expr, field_access, _, _, _, Code), string_concat(_, ".length", Code).
length_expr(Expr) :- name(Expr, qualified_name, _, _, _, Name), atom(Name), sub_atom(Name, _, _, 0, '.length'), !.


%Generate simple, direct messages for FL results.
explain_oob((X, L, Cause, Code, Loc), Explanation) :-
    format(atom(Explanation), 'Index error(~q is a bad index/size at ~q) might be caused by ~q (~q) at ~q.', [X, L, Cause, Code, Loc]).

%Values followed by the rules, and the line of the failing method (path_depth/1).
tracked_value(X) :- oob(E, L), slice_start(E, L, S), (S = (X, _) ; value_source(S, (X, _))).
failing_line(_) :- fail.
