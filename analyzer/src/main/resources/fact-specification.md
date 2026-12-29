## LogicFL's Facts Specifications

### Semantic Facts

Semantic facts represent the meaning of code fragments observed in source code.

#### argument(?arg_expr, ?index, ?m_expr).
* Corresponding Java Class: ``logicfl.locgic.codefacts.Argument``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    * arg_expr: the argument expression.
    * index: the argument is i-th argument of the method invocation.
    * m_expr: the method invocation which the argument is used.


#### assign(?lhs, ?rhs, ?line:Line).
* Corresponding Java Class: ``logicfl.locgic.codefacts.Assign``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    *  lhs: the left hand side of the assignment.
    *  rhs: the right hand side of the assignment.
    *  line: the line which the assignment appears.

#### cond_expr(?boolExpr, ?then_expr, ?else_expr, ?line:Line).
* Corresponding Java Class: ``logicfl.locgic.codefacts.CondExpr``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    *  bool_expr: the boolean expression (condition) of this conditional expression.
    *  then_expr: the expression when bool_expr is true.
    *  else_expr: the expression when bool_expr is flase.
    *  line: the line of the conditional expression.

#### method_invoc(?invoc_expr, ?method_id, ?line:Line).
* Corresponding Java Class: ``logicfl.locgic.codefacts.MethodInvoc``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    * invoc_expr: the expression of the method invocation.
    * method_id: the method id of the callee.
    * line: the line which the method is invoked.

#### param(?param_id, ?i:int, ?method_id).
* Corresponding Java Class: ``logicfl.locgic.codefacts.Param``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    *  param_id: the id of the parameter.
    *  i: the index of the parameter.
    *  method_id: the id of the method.

#### ref(?refExpr, ?expr, ?line:Line).

``ref(refExpr, expr, line)`` indicates that ``refExpr`` is referenced in ``expr`` at ``line``.

* Corresponding Java Class: ``logicfl.locgic.codefacts.Ref``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    *  refExpr: the referenced expression.
    *  expr: the expression which the ``refExpr`` was referenced.
    *  line: line which the ``refExpr`` is referenced.

#### return(?ret_val, ?method_id, ?line:Line).
* Corresponding Java Class: ``logicfl.locgic.codefacts.Return``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    *  ret_val: the expression representing the return value.
    *  method_id: the method id of the return statement.
    *  line: the line of the return statement.

#### test_failure(?failure_id, ?test_class, ?test_method).

``test_failure/3`` has a list of ``trace/6`` predicates.

* Corresponding Java Class: ``logicfl.locgic.codefacts.TestFailure``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    *  failure_id: the id of test failure.
    *  test_class: the name of test class.
    *  test_method: the name of test method.

#### throw(?method, ?exception, ?line:Line).

``throw(method, exception)`` can represent ``exception`` is thrown by ``method``.
``throw/2`` can be used for ``throw`` in a method declarations.

* Corresponding Java Class: ``logicfl.locgic.codefacts.Throw``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    *  method: either the method name or the expression of the method invocation.
    *  exception: the name of the callee.
    *  line: the line which the method is invoked. (optional)

#### trace(?trace_id, ?parent_id, ?method_id, ?line:Line, ?failure_id, ?is_target).

``parent_id`` of the ``trace/6`` at the stack top is ``failure_id``.

* Corresponding Java Class: ``logicfl.locgic.codefacts.Trace``
* Paraent Class: ``logicfl.locgic.Predicate``
* Parameters
    *  trace_id: the id of this stack trace.
    *  parent_id: the id of the parent stack trace, which calls a method in this stack trace.
    *  method_id: the method id which this stack trace indicates.
    *  line: the line of this stack trace.
    *  failure_id: the id of test failure which this stack trace belongs.
    *  is_target: ``target`` indicates that the method can be found in code base, otherwise ``non_target``.

#### null_val(?expr, ?line:Line), bool_val(?expr, ?value, ?line:Line), int_val(?expr, ?value:int, ?line:Line), length_val(?expr, ?length:int, ?line:Line), type_val(?expr, ?type, ?line:Line).

Values of expressions observed by ``DynamicAnalyzer`` while the failing test was running.
They are stored in their own file (``dynamic.facts.pl``, ``dynamic-facts.pl`` by default), apart from the static facts (``logic-fl.pl``, ``code-facts.pl``).
Each type of value has its own predicate, so that rules only search the values they use. The facts are the same for all fault kinds.

* Corresponding Java Class: ``logicfl.logic.ValueFact``
* Parent Class: ``logicfl.logic.Predicate``
* Parameters
    *  expr: an expression.
    *  line: the line of the expression.
    *  value: ``true`` or ``false`` (``bool_val/3``), or an integer (``int_val/3``: ``byte``, ``short``, ``int``, ``long``, and ``char`` as its code).
    *  length: the length of an array or a string, or the size of a JDK object which keeps it in a field (e.g., ``StringBuilder``, ``ArrayList``, ``HashMap``) (``length_val/3``).
    *  type: the runtime type of the object as a quoted class name, e.g., ``'java.lang.Long'``, ``'java.lang.Object[]'`` (``type_val/3``).
* ``null_val/2`` means that ``expr`` is ``null``.
* A boxed value (e.g., ``Integer``) has the fact of its primitive value.
* ``type_val/3`` is only recorded when the runtime type differs from the declared type of ``expr``.
* No fact means that the value was not observed. For example, an expression without ``null_val/2`` can still be ``null``.
* ``float`` and ``double`` values and the contents of strings are not recorded.
* Probes are not injected in literals, assignments, casts, object creations, and ``i++`` or ``i--``, so that they have no facts.

When the values are read is given by ``monitor.point``.
* ``exception`` (default): once, when the analyzed exception is thrown, from the methods of the code base on the stack.
  All values are those at the failure. Values in methods which already returned are not observed.
* ``line``: whenever a line on the stack trace (``monitor.target=trace``) or covered by the failing tests (``monitor.target=coverage``) is reached. The last value is kept.
  This is for failures without an exception in the code base, e.g., assertion failures.

``length_val/3`` is the length when the values are read. The size of a collection can have changed since ``line`` was executed.

#### exception(?failure_id, ?exception_class).

The analyzed exception of a test failure, recorded with stack traces. Its message is not used.

* Corresponding Java Class: ``logicfl.logic.FailureFact``
* Parameters
    *  failure_id: the id of test failure.
    *  exception_class: the class name of the exception (e.g., ``'java.lang.ArrayIndexOutOfBoundsException'``).

#### array_access(?access_expr, ?array_expr, ?index_expr, ?line:Line).
* Corresponding Java Class: ``logicfl.logic.IndexFact``
* Parameters
    *  access_expr: the array access expression ``array_expr[index_expr]``.
    *  array_expr: the accessed array.
    *  index_expr: the index expression.
    *  line: the line of the array access.

#### array_creation(?creation_expr, ?dimension_expr, ?line:Line).
* Corresponding Java Class: ``logicfl.logic.IndexFact``
* Parameters
    *  creation_expr: the array creation expression ``new T[dimension_expr]``. One fact per dimension.
    *  dimension_expr: the expression of an array dimension.
    *  line: the line of the array creation.

#### binop(?expr, ?operator, ?left_expr, ?right_expr, ?line:Line), operand(?expr, ?i:int, ?operand_expr).
* Corresponding Java Class: ``logicfl.logic.IndexFact``
* Parameters
    *  expr: an infix expression.
    *  operator: the operator as a quoted atom (e.g., ``'+'``, ``'<='``).
    *  left_expr, right_expr: the left and right operands.
    *  i, operand_expr: ``operand/3`` lists all operands including extended operands (e.g., ``a + b + c``), starting from 1.
    *  line: the line of the expression.

#### unary(?expr, ?operator, ?operand_expr, ?line:Line).
* Corresponding Java Class: ``logicfl.logic.IndexFact``
* Parameters
    *  expr: a prefix expression (e.g., ``-x``).
    *  operator: the operator as a quoted atom.
    *  operand_expr: the operand.
    *  line: the line of the expression.

### Dependence Facts

Intra-procedural program dependences, computed by ``logicfl.probe.DependenceAnalyzer`` from a statement-level control flow graph (CFG) of each method body.
They describe the code in general, independent of the kind of failures (NPE, index errors, ...), and are exported with semantic facts when ``dependence.facts=true`` (default).

* CFG nodes are statements (``stmt/5`` ids). For a ``for`` statement, its initializers, condition and updaters are separate nodes (``expr/6`` ids). The method itself is the entry node.
* ``if``/``while``/``do``/``for`` conditions, enhanced ``for`` headers, ``switch`` (to each ``case``), ``try`` (to each ``catch``), ``break``/``continue`` (with labels), ``return`` and ``throw`` are modeled. Exceptions thrown inside ``try`` blocks are approximated by ``try`` -> ``catch`` edges.
* Only direct dependences are exported. Transitive dependences are derived by rules (e.g., ``ctrl_ancestor/3`` in ``oob-rules.pl``), to keep the fact base small.
* Not exported, since they can be derived from existing facts: call relations (``method_invoc/3`` with ``find_method/2``), data dependences through fields (``assign/3``), and the CFG itself.

#### control_dep(?node, ?cond_node, ?branch).
* Corresponding Java Class: ``logicfl.logic.DependenceFact``
* Parameters
    *  node: a CFG node, which is executed (directly) depending on the outcome of ``cond_node``.
    *  cond_node: an ``if``/``while``/``do``/``switch``/``try`` statement, an enhanced ``for`` statement, or a ``for`` condition (``expr/6`` id).
    *  branch: ``true``, ``false``, ``case`` (a ``switch`` case) or ``exception`` (a ``catch`` block).
* Computed with post-dominators (Ferrante et al., 1987): ``node`` post-dominates a successor of ``cond_node`` on ``branch``, but does not strictly post-dominate ``cond_node``.
* Example: in ``if (s == null) return null; int n = s.length();``, ``control_dep(<int n = ...>, <if>, false)``, since an early exit makes the rest of the method depend on the condition.

#### def_use(?var, ?def_node, ?use_node).
* Corresponding Java Class: ``logicfl.logic.DependenceFact``
* Parameters
    *  var: a local variable or a parameter (``name_ref/4`` id, e.g., ``v_index_58``, ``p_upper_55``). Fields are not included.
    *  def_node: the CFG node defining ``var`` (a declaration with an initializer, an assignment, ``++``/``--``). A parameter is defined at the method entry, and ``def_node`` is the method id.
    *  use_node: the CFG node using ``var``, which the definition can reach without another definition (reaching definitions).
* Only the own part of a compound statement is considered for definitions and uses (e.g., the condition of an ``if`` statement, not its branches). Variables in lambdas, anonymous and local classes are not included.

### Code Facts

Code facts are mainly used to connect code entities in Prolog to actual Java code entities in source code.

#### code(?code_id, ?node_type, ?parent_id, ?loc_in_parent, ?range:Range).
* Corresponding Java Class: ``logicfl.locgic.codefacts.CodeEntity``
* Parameters
    *  code_id: the id of this code entity.
    *  node_type: AST node type of this code entity.
    *  parent_id: the id of the parent node. (optional)
    *  loc_in_parent: the code entity's locaton in its parent. (optional)
    *  range: code range of this code entity.

#### method(?method_id, ?range:Range).
* Corresponding Java Class: ``logicfl.logic.codefacts.MethodDecl``
* Paraent Class: ``logicfl.locgic.codefacts.CodeEntity``
* Parameters
    *  method_id: the declared method id.
    *  range: code range of the method.

#### block(?block_id, ?node_type, ?parent_id, ?loc_in_parent, ?range:Range).
* Corresponding Java Class: ``logicfl.logic.codefacts.CodeBlock``
* Paraent Class: ``logicfl.locgic.codefacts.CodeEntity``
* Parameters
    *  block_id: the id of this block.
    *  node_type: AST node type of this block.
    *  parent_id: the id of the parent node.
    *  loc_in_parent: the block's locaton in its parent.
    *  range: code range of this block.

#### stmt(?stmt_id, ?node_type, ?parent_id:CodeBlock, ?loc_in_parent, ?range:Range).
* Corresponding Java Class: ``logicfl.logic.codefacts.Stmt``
* Paraent Class: ``logicfl.locgic.codefacts.CodeEntity``
* Parameters
    *  stmt_id: the id of this statement.
    *  node_type: AST node type of this statement.
    *  parent_id: the id of the parent node.
    *  loc_in_parent: the statement's locaton in its parent ('statments', index), or the property name in lower snake case (e.g., ``then_statement``, ``else_statement``, ``body``) as ``block/5``.
    *  range: code range of this statement.

#### expr(?expr_id, ?node_type, ?parent_id, ?loc_in_parent, ?range:Range, ?code).
* Corresponding Java Class: ``logicfl.logic.codefacts.Expr``
* Paraent Class: ``logicfl.locgic.codefacts.CodeEntity``
* Special Case: ``ExprNone`` to represent an empty expression.
* Parameters
    *  expr_id: the id of this expression.
    *  node_type: AST node type of this expression.
    *  parent_id: the id of the parent node. (optional)
    *  loc_in_parent: the expression's locaton in its parent. (optional)
    *  range: code range of this expression.
    *  code: actual code of the expression.

#### name(?name_ref_id, ?node_type, ?parent_id, ?loc_in_parent, ?range:Range, ?name).

Note that ``name/6`` usese ``name_ref_id`` as its id. 
If the same name appears multiple times, there will be one ``name_ref/4`` predicate with multiple ``name/6`` predicates.

* Corresponding Java Class: ``logicfl.logic.codefacts.CodeName``
* Paraent Class: ``logicfl.locgic.codefacts.Expr``
* Parameters
    *  name_ref_id: the id of this name.
    *  node_type: AST node type of this name.
    *  parent_id: the id of the parent node.
    *  loc_in_parent: the name's locaton in its parent.
    *  range: code range of this name.
    *  name: actual string name.

#### literal(?literal_id, ?node_type, ?parent_id, ?loc_in_parent, ?range:Range, ?value).
* Corresponding Java Class: ``logicfl.logic.codefacts.Literal``
* Paraent Class: ``logicfl.locgic.codefacts.Expr``
* Parameters
    *  literal: the id of this literal.
    *  node_type: AST node type of this literal.
    *  parent_id: the id of the parent node.
    *  loc_in_parent: the literal's locaton in its parent.
    *  range: a code range of this literal.
    *  value: an actual value of this literal.

#### name_ref(?name_ref_id, ?name_type, ?name, ?binding_key).

``name_ref/4`` predicates to contain simple binding information of names.

* Corresponding Java Class: ``logicfl.logic.codefacts.NameRef``
* Parameters
    *  name_ref_id: the id of this name.
    *  name_type: the type of this name - varible, field, parameter, method, etc.
    *  name: actual string name.
    *  binding_key: a binding key of this name generated by Eclipse JDT.`


#### range(?class_id, ?start_pos:int, ?length:int, ?start_line:int, ?end_line:int).
* Corresponding Java Class: ``logicfl.logic.codefacts.Range``
* Parameters
    *  class_id: the class id of this range.
    *  start_pos: the start index of a code range in source code.
    *  length: the length of this code range.
    *  start_line: the start line of this code range.
    *  end_line: the end line of this code range.


#### line(?class_id, ?line_num:int)``
* Corresponding Java Class: ``logicfl.logic.codefacts.Line``
* Parameters
    *  {@code class_id}: the class id of this code line.
    *  {@code line_num}: the line number of this code line.
