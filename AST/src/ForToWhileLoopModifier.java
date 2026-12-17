import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.*;
import com.github.javaparser.ast.visitor.VoidVisitorAdapter;
import java.util.*;

/** MR9 (ID 7). The archived rewrite places the initializer in the enclosing block. */
public class ForToWhileLoopModifier extends VoidVisitorAdapter<Void> {
    private static boolean targets(ContinueStmt c, ForStmt loop) {
        Node n = c.getParentNode().orElse(null);
        while (n != null) {
            if (c.getLabel().isPresent()) {
                if (n instanceof LabeledStmt && ((LabeledStmt)n).getLabel().equals(c.getLabel().get()))
                    return ((LabeledStmt)n).getStatement() == loop;
            } else if (n instanceof ForStmt || n instanceof ForEachStmt ||
                       n instanceof WhileStmt || n instanceof DoStmt) return n == loop;
            n = n.getParentNode().orElse(null);
        }
        return false;
    }

    private static boolean safe(ForStmt loop) {
        if (!loop.getBody().isBlockStmt() || !(loop.getParentNode().orElse(null) instanceof BlockStmt))
            return false;
        if (!loop.getUpdate().isEmpty() && loop.getBody().findFirst(ContinueStmt.class,
                c -> targets(c, loop)).isPresent()) return false;
        BlockStmt parent = (BlockStmt)loop.getParentNode().get();
        for (Expression init : loop.getInitialization()) {
            if (!init.isVariableDeclarationExpr()) continue;
            for (VariableDeclarator v : init.asVariableDeclarationExpr().getVariables()) {
                String name = v.getNameAsString();
                boolean after = false;
                for (Statement sibling : parent.getStatements()) {
                    if (sibling == loop) { after = true; continue; }
                    if (sibling.findFirst(VariableDeclarator.class, x -> x.getNameAsString().equals(name)).isPresent()
                            || sibling.findFirst(Parameter.class, x -> x.getNameAsString().equals(name)).isPresent())
                        return false;
                    if (after && sibling.findFirst(NameExpr.class, x -> x.getNameAsString().equals(name)).isPresent())
                        return false;
                }
            }
        }
        return true;
    }

    static boolean applicable(CompilationUnit unit) {
        for (ForStmt loop : unit.findAll(ForStmt.class)) if (!safe(loop)) return false;
        return true;
    }

    @Override
    public void visit(ForStmt n, Void arg) {
        super.visit(n, arg);

        Expression compare = n.getCompare().orElse(new BooleanLiteralExpr(true));

        BlockStmt body = new BlockStmt();

        n.getBody().ifBlockStmt(b -> body.getStatements().addAll(b.getStatements()));
        n.getUpdate().forEach(update -> body.addStatement(new ExpressionStmt(update)));

        WhileStmt whileStmt = new WhileStmt(compare, body);

        BlockStmt parentBlock = (BlockStmt) n.getParentNode().orElse(null);
        if (parentBlock == null) {
            return;
        }

        int index = parentBlock.getStatements().indexOf(n);

        NodeList<Statement> modifiedStatements = new NodeList<>();

        modifiedStatements.addAll(parentBlock.getStatements().subList(0, index));

        n.getInitialization().forEach(init -> modifiedStatements.add(new ExpressionStmt(init)));

        modifiedStatements.add(whileStmt);

        modifiedStatements.addAll(parentBlock.getStatements().subList(index + 1, parentBlock.getStatements().size()));

        parentBlock.setStatements(modifiedStatements);
    }
}
