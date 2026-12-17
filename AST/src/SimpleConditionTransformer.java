import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.visitor.VoidVisitorAdapter;

/** MR4 (generator ID 5). Never reorder two potentially observable evaluations. */
public class SimpleConditionTransformer extends VoidVisitorAdapter<Void> {
    private static boolean comparison(BinaryExpr e) {
        return e.getOperator() == BinaryExpr.Operator.GREATER || e.getOperator() == BinaryExpr.Operator.LESS;
    }

    static boolean applicable(CompilationUnit unit) {
        for (BinaryExpr b : unit.findAll(BinaryExpr.class)) {
            if (comparison(b) && !BinaryExprModifier.canExchange(b)) return false;
        }
        return true;
    }

    @Override
    public void visit(BinaryExpr n, Void arg) {
        super.visit(n, arg);

        if (n.getOperator() == BinaryExpr.Operator.GREATER) {
            Expression left = n.getLeft();
            Expression right = n.getRight();
            n.setLeft(right);
            n.setRight(left);
            n.setOperator(BinaryExpr.Operator.LESS);
        } else if (n.getOperator() == BinaryExpr.Operator.LESS) {
            Expression left = n.getLeft();
            Expression right = n.getRight();
            n.setLeft(right);
            n.setRight(left);
            n.setOperator(BinaryExpr.Operator.GREATER);
        } else if (n.getOperator() == BinaryExpr.Operator.AND || n.getOperator() == BinaryExpr.Operator.OR) {
            EnclosedExpr enclosed = new EnclosedExpr(n.clone());
            n.replace(enclosed);
        }
    }
}
