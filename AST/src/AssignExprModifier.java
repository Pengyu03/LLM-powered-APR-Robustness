import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.Statement;
import com.github.javaparser.ast.visitor.VoidVisitorAdapter;

/** MR3 (generator ID 4). Match only the direct statements visited by the generator. */
public class AssignExprModifier extends VoidVisitorAdapter<Void> {
    private static AssignExpr candidate(Statement statement) {
        if (!statement.isExpressionStmt()) return null;
        Expression e = statement.asExpressionStmt().getExpression();
        if (!e.isAssignExpr()) return null;
        AssignExpr a = e.asAssignExpr();
        if (a.getOperator() != AssignExpr.Operator.ASSIGN || !a.getValue().isBinaryExpr()) return null;
        BinaryExpr b = a.getValue().asBinaryExpr();
        if (!a.getTarget().equals(b.getLeft()) && !a.getTarget().equals(b.getRight())) return null;
        return operator(b.getOperator()) == null ? null : a;
    }

    private static AssignExpr.Operator operator(BinaryExpr.Operator op) {
        if (op == BinaryExpr.Operator.PLUS) return AssignExpr.Operator.PLUS;
        if (op == BinaryExpr.Operator.MINUS) return AssignExpr.Operator.MINUS;
        if (op == BinaryExpr.Operator.MULTIPLY) return AssignExpr.Operator.MULTIPLY;
        if (op == BinaryExpr.Operator.DIVIDE) return AssignExpr.Operator.DIVIDE;
        return null;
    }

    private static boolean eligible(AssignExpr a) {
        if (!a.getTarget().isNameExpr()) return false;
        BinaryExpr b = a.getValue().asBinaryExpr();
        boolean left = a.getTarget().equals(b.getLeft());
        Expression other = left ? b.getRight() : b.getLeft();
        if (BinaryExprModifier.hasEffects(other)) return false;
        if (left) return true;
        // A commutative numeric operation is required when the target is on the right.
        return (b.getOperator() == BinaryExpr.Operator.PLUS ||
                b.getOperator() == BinaryExpr.Operator.MULTIPLY)
                && BinaryExprModifier.numeric(a.getTarget())
                && BinaryExprModifier.numeric(other);
    }

    static boolean applicable(CompilationUnit unit) {
        for (MethodDeclaration method : unit.findAll(MethodDeclaration.class)) {
            if (!method.getBody().isPresent()) continue;
            for (Statement s : method.getBody().get().getStatements()) {
                AssignExpr a = candidate(s);
                if (a != null && !eligible(a)) return false;
            }
        }
        return true;
    }

    @Override public void visit(MethodDeclaration method, Void arg) {
        super.visit(method, arg);
        method.getBody().ifPresent(body -> {
            for (Statement s : body.getStatements()) {
                AssignExpr a = candidate(s);
                if (a == null) continue;
                BinaryExpr b = a.getValue().asBinaryExpr();
                Expression other = a.getTarget().equals(b.getLeft()) ? b.getRight() : b.getLeft();
                s.asExpressionStmt().setExpression(new AssignExpr(a.getTarget().clone(),
                        other.clone(), operator(b.getOperator())));
            }
        });
    }
}
