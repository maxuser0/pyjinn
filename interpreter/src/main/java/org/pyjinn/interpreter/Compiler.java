// SPDX-FileCopyrightText: © 2025-2026 Greg Christiana <maxuser@pyjinn.org>
// SPDX-License-Identifier: MIT

package org.pyjinn.interpreter;

import static org.pyjinn.interpreter.Script.getSimpleTypeName;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.pyjinn.interpreter.Instruction.JumpPlaceholder;
import org.pyjinn.interpreter.Script.*;

class Compiler {
  /**
   * If globalExpressionHandler is non-null, it's called with values of global expression
   * statements.
   */
  public static void compile(
      Consumer<Object> globalExpressionHandler, Statement statement, Code code) {
    var compiler = new Compiler(globalExpressionHandler, /* withinFunction= */ false);
    compiler.compileStatement(statement, code);
  }

  public static void compileAsExpression(Expression expr, Code code) {
    var compiler = new Compiler(/* globalExpressionHandler= */ null, /* withinFunction= */ false);
    compiler.compileExpression(expr, code);
  }

  private void compileFunctionBody(int lineno, Statement statement, Code code) {
    var compiler = new Compiler(globalExpressionHandler, /* withinFunction= */ true);
    compiler.lineno = lineno;
    compiler.compileStatement(statement, code);
  }

  private enum LoopType {
    WHILE,
    FOR
  }

  // If non-null, called with values of expression statements in global context.
  private final Consumer<Object> globalExpressionHandler;

  private record CleanupBlock(DeferredJumpList jumpsToCleanup, int loopDepth, int unwindDepth) {}

  private final boolean withinFunction;
  private final Deque<LoopState> loops = new ArrayDeque<>();
  private final Deque<CleanupBlock> cleanupBlocks = new ArrayDeque<>();
  private int statementStackDepth = 0;
  private int currentUnwindDepth = 0;
  private int lineno = -1;

  private Compiler(Consumer<Object> globalExpressionHandler, boolean withinFunction) {
    this.globalExpressionHandler = globalExpressionHandler;
    this.withinFunction = withinFunction;
  }

  private record DeferredJump(int source, JumpPlaceholder placeholder) {}

  private record DeferredJumpList(List<DeferredJump> jumps, Code code) {
    DeferredJumpList(Code code) {
      this(new ArrayList<>(), code);
    }

    boolean isEmpty() {
      return jumps.isEmpty();
    }

    void createDeferredJump(int lineno, JumpPlaceholder placeholder) {
      int jumpSource = code.instructions().size();
      code.addInstruction(lineno, placeholder);
      jumps.add(new DeferredJump(jumpSource, placeholder));
    }

    void finalizeJumps() {
      int jumpTarget = code.instructions().size();
      for (var jump : jumps) {
        code.instructions().set(jump.source, jump.placeholder.createJumpTo(jumpTarget));
      }
    }
  }

  private static class LoopState {
    public final LoopType type;
    public final int continueTarget;
    public final int unwindDepth;
    private final DeferredJumpList deferredBreaks;

    public LoopState(LoopType type, int unwindDepth, Code code) {
      this.type = type;
      this.continueTarget = code.instructions().size();
      this.unwindDepth = unwindDepth;
      this.deferredBreaks = new DeferredJumpList(code);
    }

    public void addBreak(int lineno, JumpPlaceholder breakPlaceholder) {
      deferredBreaks.createDeferredJump(lineno, breakPlaceholder);
    }

    public boolean hasBreaks() {
      return !deferredBreaks.isEmpty();
    }

    public void close() {
      deferredBreaks.finalizeJumps();
    }
  }

  private LoopState loop() {
    return loops.peek();
  }

  private void addBreak(JumpPlaceholder breakPlaceholder) {
    if (loops.isEmpty()) {
      throw new IllegalStateException("break statement outside of loop");
    }
    loop().addBreak(lineno, breakPlaceholder);
  }

  private int continueTarget() {
    if (loops.isEmpty()) {
      throw new IllegalStateException("continue statement outside of loop");
    }
    return loop().continueTarget;
  }

  private void compileStatement(Statement statement, Code code) {
    if (statement.lineno() != -1) {
      lineno = statement.lineno();
    }

    if (statement instanceof StatementBlock block) {
      for (var s : block.statements()) {
        compileStatement(s, code);
      }
    } else if (statement instanceof Expression expr) {
      compileExpression(expr, code);
      if (globalExpressionHandler != null) {
        code.addInstruction(
            lineno, new Instruction.GlobalExpressionHandler(globalExpressionHandler));
      } else {
        code.addInstruction(lineno, new Instruction.PopData());
      }
    } else if (statement instanceof Import importStatement) {
      code.addInstruction(lineno, new Instruction.Import(importStatement));
    } else if (statement instanceof ImportFrom importFromStatement) {
      code.addInstruction(lineno, new Instruction.ImportFrom(importFromStatement));
    } else if (statement instanceof Assignment assign) {
      compileAssignment(assign, code);
    } else if (statement instanceof AugmentedAssignment augAssign) {
      compileAugmentedAssignment(augAssign, code);
    } else if (statement instanceof IfBlock ifBlock) {
      compileIfBlock(ifBlock, code);
    } else if (statement instanceof WhileBlock whileBlock) {
      compileWhileBlock(whileBlock, code);
    } else if (statement instanceof ForBlock forBlock) {
      compileForBlock(forBlock, code);
    } else if (statement instanceof TryBlock tryBlock) {
      compileTryBlock(tryBlock, code);
    } else if (statement instanceof WithBlock withBlock) {
      compileWithBlock(withBlock, code);
    } else if (statement instanceof MatchBlock matchBlock) {
      compileMatchBlock(matchBlock, code);
    } else if (statement instanceof FunctionDef function) {
      compileFunctionDef(function, code);
    } else if (statement instanceof ClassDef classDef) {
      compileClassDef(classDef, code);
    } else if (statement instanceof Continue continueStatement) {
      compileContinueStatement(continueStatement, code);
    } else if (statement instanceof Break breakStatement) {
      compileBreakStatement(breakStatement, code);
    } else if (statement instanceof ReturnStatement returnStatement) {
      compileReturnStatement(returnStatement, code);
    } else if (statement instanceof RaiseStatement raiseStatement) {
      compileRaiseStatement(raiseStatement, code);
    } else if (statement instanceof Deletion deletion) {
      compileDeletion(deletion, code);
    } else if (statement instanceof GlobalVarDecl) {
      ; // No instructions for global var declarations.
    } else if (statement instanceof NonlocalVarDecl) {
      ; // No instructions for nonlocal var declarations.
    } else if (statement instanceof Pass) {
      code.addInstruction(lineno, new Instruction.Nop());
    } else {
      throw new IllegalArgumentException("Unsupported statement type: " + statement.getClass());
    }
  }

  private void compileAssignment(Assignment assign, Code code) {
    compileExpression(assign.rhs(), code);
    compileStoreToTarget(assign.lhs(), assign.lineno(), code);
  }

  private void compileStoreToTarget(Expression lhs, int targetLineno, Code code) {
    lineno = targetLineno;
    if (lhs instanceof Identifier identifier) {
      var name = identifier.name();
      Integer index = code.variableNameToIndex.apply(name);
      if (index != null) {
        code.addInstruction(targetLineno, new Instruction.StoreToLocalVariableByIndex(index));
      } else {
        code.addInstruction(targetLineno, new Instruction.StoreToVariableByName(name));
      }
    } else if (lhs instanceof FieldAccess fieldAccess) {
      compileExpression(fieldAccess.object(), code);
      code.addInstruction(targetLineno, new Instruction.StoreToField(fieldAccess.field().name()));
    } else if (lhs instanceof ArrayIndex arrayIndex) {
      compileExpression(arrayIndex.array(), code);
      compileExpression(arrayIndex.index(), code);
      code.addInstruction(targetLineno, new Instruction.StoreToArrayIndex());
      // Pop ignored value from StoreToArrayIndex for consistency with __setitem__().
      code.addInstruction(targetLineno, new Instruction.PopData());
    } else if (lhs instanceof TupleLiteral lhsTuple) {
      int[] lhsIndices = new int[lhsTuple.elements().size()];
      for (int i = 0; i < lhsTuple.elements().size(); i++) {
        var name = ((Identifier) lhsTuple.elements().get(i)).name();
        Integer index = code.variableNameToIndex.apply(name);
        if (index == null) {
          // Fall back to assignment by variable names, since at least one of the lhs variables is
          // global or nonlocal.
          lhsIndices = null;
          break;
        }
        lhsIndices[i] = index;
      }
      if (lhsIndices == null) {
        code.addInstruction(
            targetLineno,
            new Instruction.StoreToVariableTupleByNames(
                lhsTuple.elements().stream().map(Identifier.class::cast).toList()));
      } else {
        code.addInstruction(
            targetLineno, new Instruction.StoreToLocalVariableTupleByIndices(lhsIndices));
      }
    } else {
      throw new IllegalArgumentException(
          "Cannot assign to %s (line %d)".formatted(lhs.getClass().getSimpleName(), targetLineno));
    }
  }

  private void compileAugmentedAssignment(AugmentedAssignment assign, Code code) {
    Expression lhs = assign.lhs();
    if (lhs instanceof Identifier identifier) {
      compileExpression(assign.rhs(), code);
      var name = identifier.name();
      Integer index = code.variableNameToIndex.apply(name);
      if (index != null) {
        code.addInstruction(lineno, new Instruction.AugmentVariableByIndex(index, assign.op()));
      } else {
        code.addInstruction(lineno, new Instruction.AugmentVariableByName(name, assign.op()));
      }
    } else if (lhs instanceof FieldAccess fieldAccess) {
      compileExpression(assign.rhs(), code);
      compileExpression(fieldAccess.object(), code);
      code.addInstruction(
          lineno, new Instruction.AugmentField(fieldAccess.field().name(), assign.op()));
    } else if (lhs instanceof ArrayIndex arrayIndex) {
      compileExpression(assign.rhs(), code);
      compileExpression(arrayIndex.array(), code);
      compileExpression(arrayIndex.index(), code);
      code.addInstruction(lineno, new Instruction.AugmentArrayIndex(assign.op()));
    } else {
      throw new IllegalArgumentException(
          "Cannot assign to %s (line %d)"
              .formatted(lhs.getClass().getSimpleName(), assign.lineno()));
    }
  }

  private void compileIfBlock(IfBlock ifBlock, Code code) {
    // if CONDITION:
    //   THEN_BODY
    //
    // compiles to instructions:
    //   [0] eval CONDITION
    //   [1] PopJumpIfFalse 3  # jumpIfBlockSource = 1, jumpIfBlockTarget = 3
    //   [2] execute THEN_BODY
    //   [3] ...
    //
    // if CONDITION:
    //   THEN_BODY
    // else:
    //   ELSE_BODY
    //
    // compiles to instructions:
    //   [0] eval CONDITION
    //   [1] PopJumpIfFalse 4  # jumpIfBlockSource = 1, jumpIfBlockTarget = 4
    //   [2] execute THEN_BODY
    //   [3] Jump 5  # jumpElseBlockSource = 3, jumpElseBlockTarget = 5
    //   [4] execute ELSE_BODY
    //   [5] ...
    //
    // Note that each "eval" and "execute" operation may expand to multiple instructions.

    var instructions = code.instructions();
    compileExpression(ifBlock.condition(), code);

    // Add a placeholder instruction to be filled in below when the jump target is known.
    var jumpIfPlaceholder = new Instruction.PopJumpIfFalse.Placeholder();
    int jumpIfBlockSource = code.addInstruction(lineno, jumpIfPlaceholder);

    compileStatement(ifBlock.thenBody(), code);

    if (ifBlock.elseBody().isEmpty()) {
      int jumpIfBlockTarget = instructions.size();
      instructions.set(jumpIfBlockSource, jumpIfPlaceholder.createJumpTo(jumpIfBlockTarget));
    } else {
      var jumpElsePlaceholder = new Instruction.Jump.Placeholder();
      int jumpElseBlockSource = code.addInstruction(lineno, jumpElsePlaceholder);

      int jumpIfBlockTarget = instructions.size();
      compileStatement(ifBlock.elseBody().get(), code);
      int jumpElseBlockTarget = instructions.size();
      instructions.set(jumpIfBlockSource, jumpIfPlaceholder.createJumpTo(jumpIfBlockTarget));
      instructions.set(jumpElseBlockSource, jumpElsePlaceholder.createJumpTo(jumpElseBlockTarget));
    }
  }

  private void compileWhileBlock(WhileBlock whileBlock, Code code) {
    // while CONDITION:
    //   BODY
    // else:
    //   ELSE_BODY
    //
    // compiles to instructions:
    //   [0] eval CONDITION
    //   [1] PopJumpIfFalse 4  # normalExit -> 4
    //   [2] execute BODY
    //   [3] Jump 0  # continueTarget = 0
    //   [4] execute ELSE_BODY (if present)
    //   [5] ...
    //
    // `continue` in BODY -> Jump 0
    // `break` in BODY -> Jump 5

    loops.push(new LoopState(LoopType.WHILE, currentUnwindDepth, code));
    compileExpression(whileBlock.condition(), code);
    var normalExit = new DeferredJumpList(code);
    normalExit.createDeferredJump(lineno, new Instruction.PopJumpIfFalse.Placeholder());
    compileStatement(whileBlock.body(), code);
    code.addInstruction(lineno, new Instruction.Jump(continueTarget()));
    var loopState = loops.pop();
    normalExit.finalizeJumps();
    whileBlock.elseBody().ifPresent(elseBody -> compileStatement(elseBody, code));
    loopState.close();
  }

  private void compileForBlock(ForBlock forBlock, Code code) {
    var vars = forBlock.vars();
    final Instruction iterVarAssignment;
    if (vars instanceof Identifier id) {
      iterVarAssignment =
          new Instruction.StoreToLocalVariableByIndex(code.variableNameToIndex.apply(id.name()));
    } else if (vars instanceof TupleLiteral lhsTuple) {
      iterVarAssignment =
          new Instruction.StoreToVariableTupleByNames(
              lhsTuple.elements().stream().map(Identifier.class::cast).toList());
    } else {
      throw new IllegalArgumentException("Unexpected loop variable type: " + vars.toString());
    }

    // for VAR, ... in ITER:
    //   BODY
    // else:
    //   ELSE_BODY
    //
    // compiles to instructions (without else):
    //   [0] eval ITER (Iterable<?> | Generator)
    //   [1] ITER is Generator ? ITER : ITER.iterator() (leave on data stack: $iterator)
    //   [2] push $next = $iterator.hasNext() ? $iterator.next() : StopIteration
    //   [3] IfStopIterationThenPopAndJump 7
    //   [4] assign VAR, ... (rhs = $next)
    //   [5] execute BODY
    //   [6] Jump 2
    //   [7] pop $iterator
    //
    // compiles to instructions (with else):
    //   [0] eval ITER (Iterable<?> | Generator)
    //   [1] ITER is Generator ? ITER : ITER.iterator() (leave on data stack: $iterator)
    //   [2] push $next = $iterator.hasNext() ? $iterator.next() : StopIteration
    //   [3] IfStopIterationThenPopAndJump 7
    //   [4] assign VAR, ... (rhs = $next)
    //   [5] execute BODY
    //   [6] Jump 2
    //   [7] pop $iterator
    //   [8] execute ELSE_BODY
    //   [9] Jump 11          (omitted if BODY has no `break`)
    //   [10] pop $iterator   (break target; omitted if BODY has no `break`)
    //   [11] ...
    //
    // `continue` in BODY -> Jump 2
    // `break` in BODY -> Jump 7 (without else) or Jump 10 (with else)

    compileExpression(forBlock.iter(), code); // [0]
    code.addInstruction(lineno, new Instruction.IterableIterator()); // [1]
    loops.push(new LoopState(LoopType.FOR, currentUnwindDepth, code));
    ++statementStackDepth;
    code.addInstruction(lineno, new Instruction.IteratorNext()); // [2]
    var normalExit = new DeferredJumpList(code);
    normalExit.createDeferredJump(
        lineno, new Instruction.IfStopIterationThenPopAndJump.Placeholder()); // [3]
    code.addInstruction(lineno, iterVarAssignment); // [4]
    compileStatement(forBlock.body(), code); // [5]
    code.addInstruction(lineno, new Instruction.Jump(continueTarget())); // [6]
    --statementStackDepth;
    var loopState = loops.pop();
    if (forBlock.elseBody().isPresent()) {
      normalExit.finalizeJumps();
      code.addInstruction(lineno, new Instruction.PopData()); // [7]
      compileStatement(forBlock.elseBody().get(), code); // [8]
      if (loopState.hasBreaks()) {
        var jumpOverBreakPop = new DeferredJumpList(code);
        jumpOverBreakPop.createDeferredJump(lineno, new Instruction.Jump.Placeholder()); // [9]
        loopState.close();
        code.addInstruction(lineno, new Instruction.PopData()); // [10]
        jumpOverBreakPop.finalizeJumps();
      }
    } else {
      normalExit.finalizeJumps();
      loopState.close();
      code.addInstruction(lineno, new Instruction.PopData()); // [7]
    }
  }

  private int countForLoopsBetween(int lowerDepthExclusive, int upperDepthInclusive) {
    int depth = loops.size();
    int count = 0;
    for (var loop : loops) {
      if (depth > lowerDepthExclusive
          && depth <= upperDepthInclusive
          && loop.type == LoopType.FOR) {
        ++count;
      }
      --depth;
    }
    return count;
  }

  private void emitPopUnwindsIfNeeded(int line, int count, Code code) {
    if (count > 0) {
      code.addInstruction(line, new Instruction.PopUnwinds(count));
    }
  }

  private void emitExitCleanupBlock(
      int exitLineno, int thisLoopDepth, int thisUnwindDepth, Code code) {
    if (!cleanupBlocks.isEmpty()) {
      var outer = cleanupBlocks.peek();
      boolean chainJumpToOuter = outer.loopDepth == thisLoopDepth;
      int forLoopsToPopOnReturn = countForLoopsBetween(outer.loopDepth, thisLoopDepth);
      int unwindsToPopOnReturn = thisUnwindDepth - outer.unwindDepth;
      int unwindsToPopOnJump =
          chainJumpToOuter
              ? (thisUnwindDepth - outer.unwindDepth)
              : (loops.isEmpty() ? 0 : (thisUnwindDepth - loops.peek().unwindDepth));
      outer.jumpsToCleanup.createDeferredJump(
          exitLineno,
          new Instruction.ExitCleanupBlock.Placeholder(
              chainJumpToOuter, forLoopsToPopOnReturn, unwindsToPopOnReturn, unwindsToPopOnJump));
    } else {
      int forLoopsToPopOnReturn = countForLoopsBetween(0, thisLoopDepth);
      int unwindsToPopOnJump = loops.isEmpty() ? 0 : (thisUnwindDepth - loops.peek().unwindDepth);
      code.addInstruction(
          exitLineno,
          new Instruction.ExitCleanupBlock(
              -1, false, forLoopsToPopOnReturn, thisUnwindDepth, unwindsToPopOnJump));
    }
  }

  private void compileTryBlock(TryBlock tryBlock, Code code) {
    var instructions = code.instructions();
    int tryLineno = tryBlock.lineno();
    boolean hasFinally = tryBlock.finallyBlock().isPresent();
    var jumpsToNormalFinally = hasFinally ? new DeferredJumpList(code) : null;
    var jumpsToUnwindFinally = hasFinally ? new DeferredJumpList(code) : null;
    var jumpsPastExceptionHandlers = hasFinally ? null : new DeferredJumpList(code);
    var exceptionHandlers = tryBlock.exceptionHandlers();
    int numHandlers = exceptionHandlers.size();

    int blockStart = instructions.size();
    int initialStackDepth = statementStackDepth;
    int tryLoopDepth = loops.size();
    int tryUnwindDepth = currentUnwindDepth;

    // Track try and except blocks with finally clauses for unwinding return/break/continue.
    if (hasFinally) {
      cleanupBlocks.push(new CleanupBlock(jumpsToUnwindFinally, tryLoopDepth, tryUnwindDepth));
    }

    compileStatement(tryBlock.tryBody(), code);

    int blockEnd = instructions.size();

    // No need to jump to finally unless there are except handlers between try and finally.
    if (hasFinally) {
      if (numHandlers > 0) {
        jumpsToNormalFinally.createDeferredJump(lineno, new Instruction.Jump.Placeholder());
      }
    } else {
      jumpsPastExceptionHandlers.createDeferredJump(lineno, new Instruction.Jump.Placeholder());
    }

    for (int i = 0; i < numHandlers; ++i) {
      var handler = exceptionHandlers.get(i);
      boolean isLastHandler = i == numHandlers - 1;

      // For the sequence of blocks 'try', 'except', ..., chain one block's range to jump to the
      // next block's start. Each 'except' block with a declared exception type gets instructions
      // inserted at its beginning that checks if the thrown exception matches the declared
      // exception type.
      code.registerExceptionalJump(
          blockStart,
          blockEnd,
          initialStackDepth,
          tryUnwindDepth,
          instructions.size(),
          Code.ExceptionClause.EXCEPT);

      blockStart = instructions.size();
      // CatchExceptionType instruction must be inside the [blockStart, blockEnd) range because that
      // instruction rethrows the exception if it doesn't match the formal exception type of the
      // 'except' clause.
      if (handler.exceptionTypeSpec().isPresent()) {
        compileExpression(handler.exceptionTypeSpec().get(), code);
        code.addInstruction(
            lineno,
            new Instruction.CatchExceptionType(handler.exceptionVariable().map(Identifier::name)));
      } else {
        code.addInstruction(lineno, new Instruction.SwallowException());
      }
      compileStatement(handler.body(), code);
      blockEnd = instructions.size();

      if (!isLastHandler) {
        if (hasFinally) {
          jumpsToNormalFinally.createDeferredJump(lineno, new Instruction.Jump.Placeholder());
        } else {
          jumpsPastExceptionHandlers.createDeferredJump(lineno, new Instruction.Jump.Placeholder());
        }
      }
    }

    if (hasFinally) {
      cleanupBlocks.pop();

      jumpsToNormalFinally.finalizeJumps();
      code.addInstruction(tryLineno, new Instruction.EnterCleanupNormal());
      var jumpPastExceptionalEntry = new Instruction.Jump.Placeholder();
      int jumpPastSource = code.addInstruction(tryLineno, jumpPastExceptionalEntry);

      code.registerExceptionalJump(
          blockStart,
          blockEnd,
          initialStackDepth,
          tryUnwindDepth,
          instructions.size(),
          Code.ExceptionClause.FINALLY);
      code.addInstruction(tryLineno, new Instruction.EnterFinallyException());

      instructions.set(jumpPastSource, jumpPastExceptionalEntry.createJumpTo(instructions.size()));
      jumpsToUnwindFinally.finalizeJumps();
      ++currentUnwindDepth;
      compileStatement(tryBlock.finallyBlock().get(), code);
      --currentUnwindDepth;
      emitExitCleanupBlock(lineno, tryLoopDepth, tryUnwindDepth, code);
    } else {
      jumpsPastExceptionHandlers.finalizeJumps();
    }
  }

  private void compileWithBlock(WithBlock withBlock, Code code) {
    compileWithItems(
        withBlock.filename(), withBlock.lineno(), withBlock.items(), 0, withBlock.body(), code);
  }

  private void compileWithItems(
      String filename,
      int withLineno,
      List<WithItem> items,
      int itemIndex,
      Statement body,
      Code code) {
    if (itemIndex >= items.size()) {
      compileStatement(body, code);
      return;
    }

    var item = items.get(itemIndex);
    var instructions = code.instructions();

    // Evaluate context manager expression -> pushes mgr (stack depth: D + 1).
    lineno = withLineno;
    compileExpression(item.contextExpr(), code);
    int mgrStackDepth = statementStackDepth + 1;

    // Validate __enter__/__exit__ (or AutoCloseable) and invoke __enter__() -> pushes enter result
    // (depth: D + 2).
    code.addInstruction(withLineno, new Instruction.WithEnter(filename, withLineno));

    // Protected range starts after __enter__() succeeds (includes optional_vars assignment).
    int blockStart = instructions.size();
    int withLoopDepth = loops.size();
    int withUnwindDepth = currentUnwindDepth;
    var jumpsToCleanup = new DeferredJumpList(code);
    cleanupBlocks.push(new CleanupBlock(jumpsToCleanup, withLoopDepth, withUnwindDepth));
    ++statementStackDepth;

    if (item.optionalVars().isPresent()) {
      compileStoreToTarget(item.optionalVars().get(), withLineno, code);
    } else {
      code.addInstruction(withLineno, new Instruction.PopData());
    }

    compileWithItems(filename, withLineno, items, itemIndex + 1, body, code);

    --statementStackDepth;
    cleanupBlocks.pop();
    int blockEnd = instructions.size();

    // Normal exit path (and target for return/break/continue inside body, when present).
    if (jumpsToCleanup.isEmpty()) {
      code.addInstruction(withLineno, new Instruction.WithExitNormal(filename, withLineno));
      code.addInstruction(withLineno, new Instruction.PopData());
    } else {
      code.addInstruction(withLineno, new Instruction.EnterCleanupNormal());
      jumpsToCleanup.finalizeJumps();
      code.addInstruction(withLineno, new Instruction.WithExitNormal(filename, withLineno));
      code.addInstruction(withLineno, new Instruction.PopData());
      emitExitCleanupBlock(withLineno, withLoopDepth, withUnwindDepth, code);
    }

    var jumpPastExceptionHandler = new Instruction.Jump.Placeholder();
    int jumpPastSource = code.addInstruction(withLineno, jumpPastExceptionHandler);

    // Exceptional exit path.
    int exceptionHandlerStart = instructions.size();
    code.registerExceptionalJump(
        blockStart,
        blockEnd,
        mgrStackDepth,
        withUnwindDepth,
        exceptionHandlerStart,
        Code.ExceptionClause.FINALLY);
    code.addInstruction(withLineno, new Instruction.WithExitException(filename, withLineno));
    code.addInstruction(withLineno, new Instruction.WithFinishException());

    instructions.set(jumpPastSource, jumpPastExceptionHandler.createJumpTo(instructions.size()));
  }

  private void compileMatchBlock(MatchBlock matchBlock, Code code) {
    // Evaluate subject once and keep it on top of the data stack while testing cases.
    // Pop it immediately before entering a matched case body (or on fallthrough) so that
    // case bodies run at the enclosing statementStackDepth.
    int matchLineno = matchBlock.lineno();
    lineno = matchLineno;
    compileExpression(matchBlock.subject(), code);

    var jumpsToEnd = new DeferredJumpList(code);
    for (var matchCase : matchBlock.cases()) {
      var failJumps = new DeferredJumpList(code);
      compilePattern(matchCase.pattern(), failJumps, code);

      if (matchCase.guard().isPresent()) {
        compileExpression(matchCase.guard().get(), code);
        failJumps.createDeferredJump(lineno, new Instruction.PopJumpIfFalse.Placeholder());
      }

      code.addInstruction(lineno, new Instruction.PopData());
      compileStatement(matchCase.body(), code);
      jumpsToEnd.createDeferredJump(lineno, new Instruction.Jump.Placeholder());

      failJumps.finalizeJumps();
    }

    code.addInstruction(matchLineno, new Instruction.PopData());
    jumpsToEnd.finalizeJumps();
  }

  private void compilePattern(MatchPattern pattern, DeferredJumpList failJumps, Code code) {
    if (pattern.lineno() != -1) {
      lineno = pattern.lineno();
    }
    switch (pattern) {
      case MatchSingleton singleton -> {
        code.addInstruction(lineno, new Instruction.DupData());
        code.addInstruction(lineno, new Instruction.Constant(singleton.value()));
        code.addInstruction(lineno, new Instruction.Comparison(Comparison.Op.IS));
        failJumps.createDeferredJump(lineno, new Instruction.PopJumpIfFalse.Placeholder());
      }
      case MatchValue matchValue -> {
        code.addInstruction(lineno, new Instruction.DupData());
        compileExpression(matchValue.value(), code);
        code.addInstruction(lineno, new Instruction.Comparison(Comparison.Op.EQ));
        failJumps.createDeferredJump(lineno, new Instruction.PopJumpIfFalse.Placeholder());
      }
      case MatchAs matchAs -> {
        if (matchAs.pattern().isPresent()) {
          compilePattern(matchAs.pattern().get(), failJumps, code);
        }
        if (matchAs.name().isPresent()) {
          String name = matchAs.name().get();
          code.addInstruction(lineno, new Instruction.DupData());
          Integer index = code.variableNameToIndex.apply(name);
          if (index != null) {
            code.addInstruction(lineno, new Instruction.StoreToLocalVariableByIndex(index));
          } else {
            code.addInstruction(lineno, new Instruction.StoreToVariableByName(name));
          }
        }
      }
      case MatchOr matchOr -> {
        var matchJumps = new DeferredJumpList(code);
        var patterns = matchOr.patterns();
        for (int i = 0; i < patterns.size(); ++i) {
          boolean isLast = i == patterns.size() - 1;
          if (isLast) {
            compilePattern(patterns.get(i), failJumps, code);
          } else {
            var nextBranchJumps = new DeferredJumpList(code);
            compilePattern(patterns.get(i), nextBranchJumps, code);
            matchJumps.createDeferredJump(lineno, new Instruction.Jump.Placeholder());
            nextBranchJumps.finalizeJumps();
          }
        }
        matchJumps.finalizeJumps();
      }
    }
  }

  private void compileFunctionDef(FunctionDef functionDef, Code code) {
    compileFunctionDefaults(functionDef, code);
    code.addInstruction(
        lineno, new Instruction.CreateFunction(functionDef, compileFunction(functionDef)));
    code.addInstruction(
        lineno, new Instruction.StoreToVariableByName(functionDef.identifier().name()));
  }

  private void compileFunctionDefaults(FunctionDef functionDef, Code code) {
    for (var keywordDefault : functionDef.keywordDefaults().reversed()) {
      if (keywordDefault == null) {
        code.addInstruction(
            lineno, new Instruction.PushData(Script.FunctionDef.NO_KEYWORD_DEFAULT));
      } else {
        compileExpression(keywordDefault, code);
      }
    }
    for (var argDefault : functionDef.defaults().reversed()) {
      compileExpression(argDefault, code);
    }
  }

  private void compileClassDef(ClassDef classDef, Code code) {
    if (classDef.bases().isEmpty() && classDef.shouldGenerateDataclassCtor()) {
      classDef.validateStandaloneDataclassFields();
    }

    // Evaluate base class expressions first (left to right), then class field defaults, then
    // method arg defaults. ClassDef.create pops them in reverse order.
    for (var base : classDef.bases()) {
      compileExpression(base, code);
    }

    for (var field : classDef.fields()) {
      field.defaultValue().ifPresent(f -> compileExpression(f, code));
    }

    for (var methodDef : classDef.methodDefs()) {
      for (var d : methodDef.defaults()) {
        compileExpression(d, code);
      }
      for (var d : methodDef.keywordDefaults()) {
        if (d == null) {
          code.addInstruction(
              lineno, new Instruction.PushData(Script.FunctionDef.NO_KEYWORD_DEFAULT));
        } else {
          compileExpression(d, code);
        }
      }
    }

    // Compiled methods are not pushed onto or popped from the data stack, so store them in the
    // compiled class in their natural (forward) order.
    var compiledMethods = classDef.methodDefs().stream().map(this::compileFunction).toList();

    code.addInstruction(
        lineno,
        new Instruction.DefineClass(new Instruction.CompiledClass(classDef, compiledMethods)));
  }

  private Code compileFunction(FunctionDef function) {
    var code =
        new Code(
            function.globals(),
            function.nonlocals(),
            function.localVariableNameToIndex(),
            function.localVariableNames());
    compileFunctionBody(function.lineno(), function.body(), code);

    if (!function.identifier().name().isEmpty()) {
      // For named (non-lambda) functions, add trailing null return in case there are no earlier
      // returns or earlier returns don't cover all code paths.
      code.addInstruction(lineno, new Instruction.PushData(null));
      code.addInstruction(lineno, new Instruction.FunctionReturn());
    }
    return code;
  }

  private void compileContinueStatement(Continue continueStatement, Code code) {
    int target = continueTarget();
    if (!cleanupBlocks.isEmpty() && cleanupBlocks.peek().loopDepth == loops.size()) {
      var innerCleanup = cleanupBlocks.peek();
      emitPopUnwindsIfNeeded(lineno, currentUnwindDepth - innerCleanup.unwindDepth, code);
      code.addInstruction(lineno, new Instruction.StartUnwindJump(target));
      innerCleanup.jumpsToCleanup.createDeferredJump(lineno, new Instruction.Jump.Placeholder());
    } else {
      emitPopUnwindsIfNeeded(lineno, currentUnwindDepth - loop().unwindDepth, code);
      code.addInstruction(lineno, new Instruction.Jump(target));
    }
  }

  private void compileBreakStatement(Break breakStatement, Code code) {
    if (loops.isEmpty()) {
      throw new IllegalStateException("break statement outside of loop");
    }
    if (!cleanupBlocks.isEmpty() && cleanupBlocks.peek().loopDepth == loops.size()) {
      var innerCleanup = cleanupBlocks.peek();
      emitPopUnwindsIfNeeded(lineno, currentUnwindDepth - innerCleanup.unwindDepth, code);
      addBreak(new Instruction.StartUnwindJump.Placeholder());
      innerCleanup.jumpsToCleanup.createDeferredJump(lineno, new Instruction.Jump.Placeholder());
    } else {
      emitPopUnwindsIfNeeded(lineno, currentUnwindDepth - loop().unwindDepth, code);
      addBreak(new Instruction.Jump.Placeholder());
    }
  }

  private void compileReturnStatement(ReturnStatement returnStatement, Code code) {
    if (!withinFunction) {
      throw new IllegalStateException("'return' outside function");
    }

    var returnValue = returnStatement.returnValue();
    if (returnValue == null) {
      code.addInstruction(lineno, new Instruction.PushData(null));
    } else {
      compileExpression(returnValue, code);
    }

    int lowerLoopDepth = cleanupBlocks.isEmpty() ? 0 : cleanupBlocks.peek().loopDepth;
    int innerForLoops = countForLoopsBetween(lowerLoopDepth, loops.size());
    if (cleanupBlocks.isEmpty()) {
      code.addInstruction(
          lineno, new Instruction.FunctionReturn(innerForLoops, currentUnwindDepth));
    } else {
      var innerCleanup = cleanupBlocks.peek();
      code.addInstruction(
          lineno,
          new Instruction.StartUnwindReturn(
              innerForLoops, currentUnwindDepth - innerCleanup.unwindDepth));
      innerCleanup.jumpsToCleanup.createDeferredJump(lineno, new Instruction.Jump.Placeholder());
    }
  }

  private void compileRaiseStatement(RaiseStatement raiseStatement, Code code) {
    compileExpression(raiseStatement.exception(), code);
    code.addInstruction(lineno, new Instruction.RaiseException());
  }

  private void compileDeletion(Deletion deletion, Code code) {
    for (var target : deletion.targets()) {
      if (target instanceof Identifier id) {
        code.addInstruction(lineno, new Instruction.DeleteVariable(id.name()));
      } else if (target instanceof ArrayIndex arrayIndex) {
        compileExpression(arrayIndex.array(), code);
        compileExpression(arrayIndex.index(), code);
        code.addInstruction(lineno, new Instruction.DeleteArrayIndex());
      } else {
        throw new IllegalArgumentException("Cannot delete value: " + target.toString());
      }
    }
  }

  private void compileFunctionCall(FunctionCall call, Code code) {
    compileExpression(call.method(), code);
    int numArgs = 0;
    for (var kwarg : call.kwargs().reversed()) {
      compileExpression(kwarg.value(), code);
      code.addInstruction(lineno, new Instruction.CreateKeywordArg(kwarg.name()));
      ++numArgs;
    }
    for (var param : call.params().reversed()) {
      compileExpression(param, code);
      ++numArgs;
    }
    code.addInstruction(
        lineno, new Instruction.FunctionCall(call.filename(), call.lineno(), numArgs));
  }

  private void compileBoundMethod(BoundMethodExpression boundMethod, Code code) {
    compileExpression(boundMethod.object(), code);
    code.addInstruction(
        lineno,
        new Instruction.BoundMethod(
            boundMethod.methodId().name(), boundMethod.symbolCache(), boundMethod.object()));
  }

  private void compileExpressionOrPushNull(Optional<Expression> expr, Code code) {
    if (expr.isPresent()) {
      compileExpression(expr.get(), code);
    } else {
      code.addInstruction(lineno, new Instruction.PushData(null));
    }
  }

  private void compileExpression(Expression expr, Code code) {
    if (expr instanceof Identifier identifier) {
      var name = identifier.name();
      Integer index = code.variableNameToIndex.apply(name);
      if (index != null) {
        code.addInstruction(lineno, new Instruction.LoadFromLocalVariableByIndex(index));
      } else {
        code.addInstruction(lineno, new Instruction.LoadFromVariableByName(name));
      }
    } else if (expr instanceof TupleLiteral tuple) {
      compileTupleLiteral(tuple, code);
    } else if (expr instanceof ListLiteral list) {
      compileListLiteral(list, code);
    } else if (expr instanceof SetLiteral set) {
      compileSetLiteral(set, code);
    } else if (expr instanceof FunctionCall functionCall) {
      compileFunctionCall(functionCall, code);
    } else if (expr instanceof BoundMethodExpression boundMethod) {
      compileBoundMethod(boundMethod, code);
    } else if (expr instanceof StarredExpression starred) {
      compileExpression(starred.value(), code);
      code.addInstruction(lineno, new Instruction.Star());
    } else if (expr instanceof ConstantExpression constant) {
      code.addInstruction(lineno, new Instruction.Constant(constant.value()));
    } else if (expr instanceof JavaClassCall javaClassCall) {
      code.addInstruction(lineno, new Instruction.LoadJavaClass(javaClassCall));
    } else if (expr instanceof ContextIdentifier) {
      code.addInstruction(lineno, new Instruction.ContextIdentifier());
    } else if (expr instanceof UnaryOp unaryOp) {
      compileExpression(unaryOp.operand(), code);
      code.addInstruction(lineno, new Instruction.UnaryOp(unaryOp.op()));
    } else if (expr instanceof BinaryOp binaryOp) {
      compileExpression(binaryOp.lhs(), code);
      compileExpression(binaryOp.rhs(), code);
      code.addInstruction(lineno, new Instruction.BinaryOp(binaryOp.op()));
    } else if (expr instanceof Comparison comparison) {
      compileExpression(comparison.lhs(), code);
      compileExpression(comparison.rhs(), code);
      // If comparison is "lhs not in rhs", compile as "not (lhs in rhs)" to simplify use of rhs
      // overload __contains__.
      if (comparison.op() == Comparison.Op.NOT_IN) {
        code.addInstruction(lineno, new Instruction.Comparison(Comparison.Op.IN));
        code.addInstruction(lineno, new Instruction.UnaryOp(UnaryOp.Op.NOT));
      } else {
        code.addInstruction(lineno, new Instruction.Comparison(comparison.op()));
      }
    } else if (expr instanceof FieldAccess fieldAccess) {
      compileExpression(fieldAccess.object(), code);
      code.addInstruction(lineno, new Instruction.FieldAccess(fieldAccess));
    } else if (expr instanceof ArrayIndex arrayIndex) {
      compileExpression(arrayIndex.array(), code);
      compileExpression(arrayIndex.index(), code);
      code.addInstruction(lineno, new Instruction.ArrayIndex());
    } else if (expr instanceof SliceExpression slice) {
      compileExpressionOrPushNull(slice.start(), code);
      compileExpressionOrPushNull(slice.stop(), code);
      compileExpressionOrPushNull(slice.step(), code);
      code.addInstruction(lineno, new Instruction.Slice());
    } else if (expr instanceof DictLiteral dict) {
      int numItems = dict.keys().size();
      var keys = dict.keys();
      var values = dict.values();
      for (int i = 0; i < numItems; ++i) {
        compileExpression(keys.get(i), code);
        compileExpression(values.get(i), code);
      }
      code.addInstruction(lineno, new Instruction.CreateDict(numItems));
    } else if (expr instanceof FormattedString fstr) {
      for (var value : fstr.values()) {
        compileExpression(value, code);
      }
      code.addInstruction(lineno, new Instruction.FormattedString(fstr.values().size()));
    } else if (expr instanceof FormattedValue formattedValue) {
      compileExpression(formattedValue.value(), code);
      code.addInstruction(lineno, new Instruction.FormattedValue(formattedValue.format()));
    } else if (expr instanceof Lambda lambda) {
      compileFunctionDefaults(lambda.functionDef(), code);
      code.addInstruction(
          lineno,
          new Instruction.CreateFunction(
              lambda.functionDef(), compileFunction(lambda.functionDef())));
    } else if (expr instanceof WalrusExpression walrusExpr) {
      compileExpression(walrusExpr.rhs(), code);
      code.addInstruction(lineno, new Instruction.WalrusOperator(walrusExpr.identifier().name()));
    } else if (expr instanceof BoolOp boolOp) {
      // source: VALUE1 and VALUE2 and VALUE3...
      // [0] eval VALUE1
      // [1] JumpIfFalseOrPop 5
      // [2] eval VALUE2
      // [3] JumpIfFalseOrPop 5
      // [4] eval VALUE3
      // [5] ...

      // source: VALUE1 or VALUE2 or VALUE3...
      // [0] eval VALUE1
      // [1] JumpIfTrueOrPop 5
      // [2] eval VALUE2
      // [3] JumpIfTrueOrPop 5
      // [4] eval VALUE3
      // [5] ...

      var values = boolOp.values();
      var placeholderJump =
          boolOp.op() == BoolOp.Op.AND
              ? new Instruction.JumpIfFalseOrPop.Placeholder()
              : new Instruction.JumpIfTrueOrPop.Placeholder();
      var placeholderJumpPositions = new ArrayList<Integer>();

      compileExpression(values.get(0), code);
      for (int i = 1; i < values.size(); ++i) {
        placeholderJumpPositions.add(code.addInstruction(lineno, placeholderJump));
        compileExpression(boolOp.values().get(i), code);
      }

      var instructions = code.instructions();
      int jumpTarget = instructions.size();
      var jumpInstruction = placeholderJump.createJumpTo(jumpTarget);
      for (int jumpSource : placeholderJumpPositions) {
        instructions.set(jumpSource, jumpInstruction);
      }
    } else if (expr instanceof IfExpression ifExpr) {
      // source: BODY if TEST else OR_ELSE
      // [0] eval TEST
      // [1] PopJumpIfFalse 4  # elseJumpSource = 1, elseJumpTarget = 4
      // [2] eval BODY
      // [3] Jump 5  # skipElseJumpSource = 3, skipElseJumpTarget = 5
      // [4] eval OR_ELSE
      // [5] ...
      //
      // Note that each "eval" operation may expand to multiple instructions.
      compileExpression(ifExpr.test(), code);

      var elseJumpPlaceholder = new Instruction.PopJumpIfFalse.Placeholder();
      int elseJumpSource = code.addInstruction(lineno, elseJumpPlaceholder);

      compileExpression(ifExpr.body(), code);

      var skipElseJumpPlaceholder = new Instruction.Jump.Placeholder();
      int skipElseJumpSource = code.addInstruction(lineno, skipElseJumpPlaceholder);

      var instructions = code.instructions();
      int atElseJumpTarget = instructions.size();
      compileExpression(ifExpr.orElse(), code);
      int afterElseJumpTarget = instructions.size();

      instructions.set(elseJumpSource, elseJumpPlaceholder.createJumpTo(atElseJumpTarget));
      instructions.set(
          skipElseJumpSource, skipElseJumpPlaceholder.createJumpTo(afterElseJumpTarget));
    } else if (expr instanceof ListComprehension listComp) {
      // source: [TRANSFORM for TARGET in ITER if IFS[0]...]
      var listCompCode = new Code();
      var vars = listComp.target();
      final Instruction iterVarAssignment;
      if (vars instanceof Identifier id) {
        iterVarAssignment = new Instruction.StoreToVariableByName(id.name());
        listCompCode.variableNames = List.of(id.name());
        String varName = id.name();
        listCompCode.variableNameToIndex = name -> varName.equals(name) ? 0 : null;
      } else if (vars instanceof TupleLiteral lhsTuple) {
        iterVarAssignment =
            new Instruction.StoreToVariableTupleByNames(
                lhsTuple.elements().stream().map(Identifier.class::cast).toList());
        listCompCode.variableNames = new ArrayList<>();
        var argNameToIndex = new HashMap<String, Integer>();
        for (int i = 0; i < lhsTuple.elements().size(); ++i) {
          String name = ((Identifier) lhsTuple.elements().get(i)).name();
          listCompCode.variableNames.add(name);
          argNameToIndex.put(name, i);
        }
        listCompCode.variableNameToIndex = argNameToIndex::get;
      } else {
        throw new IllegalArgumentException("Unexpected loop variable type: " + vars.toString());
      }

      listCompCode.addInstruction(lineno, new Instruction.LoadList(0));
      compileExpression(listComp.iter(), listCompCode);
      listCompCode.addInstruction(lineno, new Instruction.IterableIterator());
      loops.push(new LoopState(LoopType.FOR, currentUnwindDepth, listCompCode));
      listCompCode.addInstruction(lineno, new Instruction.IteratorNext());
      addBreak(new Instruction.IfStopIterationThenPopAndJump.Placeholder());

      // Optimization: Skip assignment if the transform is the same as the target variable and there
      // are no if clauses. This allows the result of IteratorNext to pass directly to
      // AppendListAtOffset without intervening instructions for pushing/popping the same value
      // redundantly.
      if (!(listComp.ifs().isEmpty()
          && vars instanceof Identifier
          && vars.equals(listComp.transform()))) {
        listCompCode.addInstruction(lineno, iterVarAssignment);
        for (var ifClause : listComp.ifs()) {
          compileExpression(ifClause, listCompCode);
          listCompCode.addInstruction(lineno, new Instruction.PopJumpIfFalse(continueTarget()));
        }
        compileExpression(listComp.transform(), listCompCode);
      }

      listCompCode.addInstruction(lineno, new Instruction.AppendListAtOffset(-3));
      listCompCode.addInstruction(lineno, new Instruction.Jump(continueTarget()));
      loops.pop().close();
      listCompCode.addInstruction(lineno, new Instruction.PopData()); // pop iter
      listCompCode.addInstruction(lineno, new Instruction.FunctionReturn());

      var function =
          new FunctionDef(
              lineno,
              /* enclosingClassName= */ "<>",
              new Identifier("<listcomp>"),
              /* decorators= */ List.of(),
              /* args= */ List.of(),
              /* vararg= */ Optional.empty(),
              /* kwarg= */ Optional.empty(),
              /* defaults= */ List.of(),
              /* keywordOnlyArgs= */ List.of(),
              /* keywordDefaults= */ List.of(),
              new Pass(), // Body statement is unused because listCompCode is executed directly.
              /* globals= */ Set.of(),
              /* nonlocals= */ Set.of(),
              /* localVariableNameToIndex= */ name -> null, // No variable lookups needed.
              /* localVariableNames= */ List.of(),
              /* hasYieldExpression= */ false,
              /* isAsync= */ false);

      code.addInstruction(
          lineno, new Instruction.NullaryCompileOnlyFunctionCall(function, listCompCode));
    } else if (expr instanceof AwaitExpression awaitExpr) {
      // Evaluate the awaitable (the Coroutine)
      compileExpression(awaitExpr.operand(), code);

      // Verify/Prepare Awaitable (Replaces IterableIterator)
      code.addInstruction(lineno, new Instruction.GetAwaitable());

      // Push seed value (null)
      code.addInstruction(lineno, new Instruction.PushData(null));

      // --- START DELEGATION LOOP ---
      int generatorSendSource = code.instructions().size();

      // Send value down to Coroutine (catches StopIteration internally)
      code.addInstruction(lineno, new Instruction.GeneratorSend());

      // If Coroutine finished (StopIteration), jump to cleanup
      var jumpToFinishPlaceholder = new Instruction.IfPeekStopIterationThenJump.Placeholder();
      int jumpToFinishSource = code.addInstruction(lineno, jumpToFinishPlaceholder);

      // Yield the suspension signal up to the caller
      code.addInstruction(lineno, new Instruction.Yield());

      // Loop back to send the caller's response back down
      code.addInstruction(lineno, new Instruction.Jump(generatorSendSource));
      // --- END DELEGATION LOOP ---

      // Extract return value
      int finishTarget = code.addInstruction(lineno, new Instruction.FinishYieldFrom());

      code.instructions()
          .set(jumpToFinishSource, jumpToFinishPlaceholder.createJumpTo(finishTarget));
    } else if (expr instanceof YieldExpression yieldExpression) {
      compileExpression(yieldExpression.operand(), code);
      code.addInstruction(lineno, new Instruction.Yield());
    } else if (expr instanceof YieldFromExpression yieldFromExpression) {
      // source: yield from ITER
      // [0] push(`yield from` operand)
      // [1] IterableIterator: ITER = pop(); push(ITER is Generator GEN ? GEN : ITER.iterator())
      // [2] push(VALUE_TO_SEND_DOWN = null)  // to seed generator
      // [3] GeneratorSend:
      //       VALUE_TO_SEND_DOWN = pop(),
      //       (if ITER is Generator GEN then GEN.send(VALUE_TO_SEND_DOWN)
      //        else ITER.hasNext() ? ITER.next() : StopIteration
      //       ) -> push VALUE_TO_SEND_UP
      // [4] IfPeekStopIterationThenJump -> [7]
      // [5] Yield VALUE_TO_SEND_UP
      // [6] Jump 3
      // [7] FinishYieldFrom: pop STOP_ITERATION, pop ITER, push STOP_ITERATION.value

      compileExpression(yieldFromExpression.operand(), code); // [0]
      code.addInstruction(lineno, new Instruction.IterableIterator()); // [1]
      code.addInstruction(lineno, new Instruction.PushData(null)); // [2]
      int generatorSendSource = code.instructions().size();
      code.addInstruction(lineno, new Instruction.GeneratorSend()); // [3]

      var jumpToFinishPlaceholder = new Instruction.IfPeekStopIterationThenJump.Placeholder();
      int jumpToFinishSource = code.addInstruction(lineno, jumpToFinishPlaceholder); // [4]

      code.addInstruction(lineno, new Instruction.Yield()); // [5]
      code.addInstruction(lineno, new Instruction.Jump(generatorSendSource)); // [6]
      int finishTarget = code.addInstruction(lineno, new Instruction.FinishYieldFrom()); // [7]

      code.instructions()
          .set(jumpToFinishSource, jumpToFinishPlaceholder.createJumpTo(finishTarget));
    } else {
      throw new UnsupportedOperationException(
          "Expression type not supported: " + getSimpleTypeName(expr));
    }
  }

  private void compileTupleLiteral(TupleLiteral tuple, Code code) {
    // Push elements' values onto the stack in head to tail order.
    for (var element : tuple.elements()) {
      compileExpression(element, code);
    }
    code.addInstruction(lineno, new Instruction.LoadTuple(tuple.elements().size()));
  }

  private void compileListLiteral(ListLiteral list, Code code) {
    // Push elements' values onto the stack in head to tail order.
    for (var element : list.elements()) {
      compileExpression(element, code);
    }
    code.addInstruction(lineno, new Instruction.LoadList(list.elements().size()));
  }

  private void compileSetLiteral(SetLiteral set, Code code) {
    // Push elements' values onto the stack in head to tail order.
    for (var element : set.elements()) {
      compileExpression(element, code);
    }
    code.addInstruction(lineno, new Instruction.LoadSetFromElements(set.elements().size()));
  }
}
