import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.stmt.*;
import com.github.javaparser.ast.visitor.VoidVisitorAdapter;
import java.util.*;

/** MR8 (ID 6). Move only declarations, leaving evaluations in statement order. */
public class VariableDeclarationHoister extends VoidVisitorAdapter<Void> {
    private static VariableDeclarationExpr declaration(Statement s) {
        if (!s.isExpressionStmt()) return null;
        return s.asExpressionStmt().getExpression().toVariableDeclarationExpr().orElse(null);
    }

    private static boolean safe(BlockStmt body) {
        Set<String> earlier = new HashSet<>();
        for (Statement s : body.getStatements()) {
            VariableDeclarationExpr d = declaration(s);
            if (d != null) {
                for (VariableDeclarator v : d.getVariables()) {
                    String name = v.getNameAsString();
                    if (v.getType().isVarType() || v.getType().asString().equals("var")
                            || v.getInitializer().filter(Expression::isArrayInitializerExpr).isPresent()
                            || earlier.contains(name)) return false;
                    if (body.findAll(VariableDeclarator.class,
                            x -> x.getNameAsString().equals(name)).size() != 1) return false;
                }
            }
            s.findAll(NameExpr.class).forEach(n -> earlier.add(n.getNameAsString()));
            s.findAll(Parameter.class).forEach(p -> earlier.add(p.getNameAsString()));
        }
        return true;
    }

    static boolean applicable(CompilationUnit unit) {
        for (MethodDeclaration m : unit.findAll(MethodDeclaration.class))
            if (m.getBody().isPresent() && !safe(m.getBody().get())) return false;
        for (ConstructorDeclaration c : unit.findAll(ConstructorDeclaration.class))
            if (!safe(c.getBody())) return false;
        return true;
    }

    @Override
    public void visit(MethodDeclaration n, Void arg) {
        super.visit(n, arg);
        n.getBody().ifPresent(this::hoistVariableDeclarations);
    }

    @Override
    public void visit(ConstructorDeclaration n, Void arg) {
        super.visit(n, arg);
        hoistVariableDeclarations(n.getBody());
    }

    private void hoistVariableDeclarations(BlockStmt body) {
        List<Statement> hoistedDeclarations = new LinkedList<>();
        List<Statement> otherStatements = new LinkedList<>();

        for (Statement stmt : body.getStatements()) {
            if (stmt instanceof ExpressionStmt) {
                ExpressionStmt exprStmt = (ExpressionStmt) stmt;
                if (exprStmt.getExpression() instanceof VariableDeclarationExpr) {
                    VariableDeclarationExpr varDeclExpr = (VariableDeclarationExpr) exprStmt.getExpression();
                    if (varDeclExpr.getVariables().stream().allMatch(v -> !v.getInitializer().isPresent())) {
                        hoistedDeclarations.add(stmt);
                    } else {
                        varDeclExpr.getVariables().forEach(v -> {
                            Type type = v.getType();
                            String name = v.getNameAsString();
                            VariableDeclarationExpr decl = new VariableDeclarationExpr(type, name);
                            hoistedDeclarations.add(new ExpressionStmt(decl));
                            v.getInitializer().ifPresent(init -> {
                                AssignExpr assignExpr = new AssignExpr(new NameExpr(name), init, AssignExpr.Operator.ASSIGN);
                                otherStatements.add(new ExpressionStmt(assignExpr));
                            });
                        });
                    }
                    continue;
                }
            }
            otherStatements.add(stmt);
        }

        body.getStatements().clear();
        body.getStatements().addAll(hoistedDeclarations);
        body.getStatements().addAll(otherStatements);
    }
}
