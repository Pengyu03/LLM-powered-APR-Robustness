import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.visitor.VoidVisitorAdapter;
import java.util.*;

/** MR5 (generator ID 8). Input checks also serve MR3 and MR4. */
public class BinaryExprModifier extends VoidVisitorAdapter<Void> {
    private static final Set<String> NUMERIC = new HashSet<>(Arrays.asList(
            "byte", "short", "int", "long", "char", "float", "double"));

    static boolean hasEffects(Expression e) {
        if (!e.findAll(MethodCallExpr.class).isEmpty() || !e.findAll(AssignExpr.class).isEmpty()
                || !e.findAll(ObjectCreationExpr.class).isEmpty()) return true;
        for (UnaryExpr u : e.findAll(UnaryExpr.class)) {
            String op = u.getOperator().asString();
            if (op.equals("++") || op.equals("--")) return true;
        }
        return false;
    }

    private static Node scope(Node n) {
        while (!(n instanceof CallableDeclaration) && n.getParentNode().isPresent()) {
            n = n.getParentNode().get();
        }
        return n;
    }

    // Only trust unambiguous declarations in the input snippet. No project classpath is required.
    private static String type(Expression e) {
        if (e.isEnclosedExpr()) return type(e.asEnclosedExpr().getInner());
        if (e.isCastExpr()) return e.asCastExpr().getType().asString();
        if (e.isStringLiteralExpr()) return "String";
        if (e.isIntegerLiteralExpr() || e.isCharLiteralExpr()) return "int";
        if (e.isLongLiteralExpr()) return "long";
        if (e.isDoubleLiteralExpr()) return e.toString().matches(".*[fF]$") ? "float" : "double";
        if (e.isNameExpr()) {
            String name = e.asNameExpr().getNameAsString();
            Set<String> types = new HashSet<>();
            Node owner = scope(e);
            for (VariableDeclarator v : owner.findAll(VariableDeclarator.class)) {
                if (v.getNameAsString().equals(name)) types.add(v.getType().asString());
            }
            for (Parameter p : owner.findAll(Parameter.class)) {
                if (p.getNameAsString().equals(name)) types.add(p.getType().asString());
            }
            if (types.size() == 1) return types.iterator().next();
            if (types.isEmpty()) {
                for (FieldDeclaration f : e.findRootNode().findAll(FieldDeclaration.class))
                    for (VariableDeclarator v : f.getVariables())
                        if (v.getNameAsString().equals(name)) types.add(v.getType().asString());
                if (types.size() == 1) return types.iterator().next();
            }
        }
        if (e.isArrayAccessExpr()) {
            String t = type(e.asArrayAccessExpr().getName());
            if (t.endsWith("[]")) return t.substring(0, t.length() - 2);
        }
        if (e.isUnaryExpr()) {
            String t = type(e.asUnaryExpr().getExpression());
            if (NUMERIC.contains(t)) return promote("int", t);
        }
        if (e.isMethodCallExpr()) {
            MethodCallExpr call = e.asMethodCallExpr();
            String name = call.getNameAsString();
            if (call.getScope().isPresent() && call.getScope().get().toString().equals("String")
                    && name.equals("valueOf")) return "String";
            if (!call.getScope().isPresent()) {
                List<MethodDeclaration> ms = e.findRootNode().findAll(MethodDeclaration.class,
                        m -> m.getNameAsString().equals(name) && m.getParameters().size() == call.getArguments().size());
                if (ms.size() == 1) return ms.get(0).getType().asString();
            }
        }
        if (e.isBinaryExpr()) {
            BinaryExpr b = e.asBinaryExpr();
            String left = type(b.getLeft()), right = type(b.getRight());
            if (b.getOperator() == BinaryExpr.Operator.PLUS && (string(left) || string(right))) return "String";
            if (Arrays.asList("+", "-", "*", "/", "%").contains(b.getOperator().asString()))
                return promote(left, right);
        }
        return "";
    }

    private static String promote(String a, String b) {
        if (!NUMERIC.contains(a) || !NUMERIC.contains(b)) return "";
        for (String t : Arrays.asList("double", "float", "long"))
            if (a.equals(t) || b.equals(t)) return t;
        return "int";
    }

    static boolean numeric(Expression e) { return NUMERIC.contains(type(e)); }

    private static boolean string(String t) {
        return t.equals("String") || t.equals("java.lang.String");
    }

    private static boolean stable(Expression e) {
        if (e.isNameExpr() || e.isLiteralExpr()) return true;
        if (e.isEnclosedExpr()) return stable(e.asEnclosedExpr().getInner());
        if (!e.isBinaryExpr()) return false;
        BinaryExpr b = e.asBinaryExpr();
        return Arrays.asList("+", "-", "*").contains(b.getOperator().asString())
                && stable(b.getLeft()) && stable(b.getRight());
    }

    static boolean canExchange(BinaryExpr b) {
        Expression l = b.getLeft(), r = b.getRight();
        if (!b.findAll(AssignExpr.class).isEmpty()) return false;
        for (UnaryExpr u : b.findAll(UnaryExpr.class)) {
            String op = u.getOperator().asString();
            if (op.equals("++") || op.equals("--")) return false;
        }
        if (stable(l) && stable(r)) return true;
        if (stable(l) && (!hasEffects(r) || stableLocal(l))) return true;
        if (stable(r) && (!hasEffects(l) || stableLocal(r))) return true;
        return false;
    }

    private static boolean stableLocal(Expression e) {
        if (e.isLiteralExpr()) return true;
        if (!e.isNameExpr() || !numeric(e)) return false;
        String name = e.asNameExpr().getNameAsString();
        return scope(e).findFirst(Parameter.class, p -> p.getNameAsString().equals(name)).isPresent()
                || scope(e).findFirst(VariableDeclarator.class, v -> v.getNameAsString().equals(name)).isPresent();
    }

    private static boolean literalConcat(BinaryExpr b) {
        return b.getOperator() == BinaryExpr.Operator.PLUS &&
                (b.getLeft().isStringLiteralExpr() || b.getRight().isStringLiteralExpr());
    }

    // The historical screen considers only operations reached by the original visitor.
    static boolean applicable(CompilationUnit unit) {
        for (BinaryExpr b : unit.findAll(BinaryExpr.class)) {
            if (b.getOperator() == BinaryExpr.Operator.DIVIDE) return false;
            if (literalConcat(b)) continue;
            if (b.getOperator() == BinaryExpr.Operator.PLUS && string(type(b))) return false;
            if (b.getOperator() == BinaryExpr.Operator.MINUS && incompatibleNegation(b)) return false;
            if (b.getOperator() == BinaryExpr.Operator.PLUS || b.getOperator() == BinaryExpr.Operator.MULTIPLY) {
                if (!canExchange(b) && !pairedMapReads(b)) return false;
            }
        }
        return true;
    }

    private static boolean incompatibleNegation(BinaryExpr b) {
        String t = type(b), right = type(b.getRight());
        return !t.isEmpty() && !t.equals(promote("int", right));
    }

    // Recognize a pair of read-only lookups on a local HashMap. Require numeric
    // values, stable keys (or lists of them), and no receiver reassignment.
    private static boolean pairedMapReads(BinaryExpr b) {
        if (!b.getLeft().isMethodCallExpr() || !b.getRight().isMethodCallExpr()) return false;
        MethodCallExpr a = b.getLeft().asMethodCallExpr(), c = b.getRight().asMethodCallExpr();
        if (!a.getScope().isPresent() || !a.getScope().equals(c.getScope())) return false;
        Expression receiver = a.getScope().get();
        if (!receiver.isNameExpr()) return false;
        String t = type(receiver).replace(" ", "");
        if (!t.startsWith("Map<") && !t.startsWith("HashMap<")) return false;
        int split = t.lastIndexOf(',');
        if (split < 0 || !t.endsWith(">")) return false;
        String valueType = t.substring(split + 1, t.length() - 1);
        if (!Arrays.asList("Integer", "Long", "Byte", "Short", "Double", "Float").contains(valueType))
            return false;
        if (scope(b).findFirst(AssignExpr.class, assignment -> assignment.getTarget().equals(receiver)).isPresent())
            return false;
        if (!scope(b).findFirst(VariableDeclarator.class, v ->
                v.getNameAsString().equals(receiver.toString()) && v.getInitializer().isPresent()
                && v.getInitializer().get().isObjectCreationExpr()
                && v.getInitializer().get().asObjectCreationExpr().getType().getNameAsString().equals("HashMap")).isPresent())
            return false;
        for (MethodCallExpr call : Arrays.asList(a, c)) {
            if (!call.getNameAsString().equals("get") || call.getArguments().size() != 1) return false;
            if (stableLocal(call.getArgument(0))) continue;
            if (!call.getArgument(0).isMethodCallExpr()) return false;
            MethodCallExpr key = call.getArgument(0).asMethodCallExpr();
            if (!key.getNameAsString().equals("asList") || !key.getScope().isPresent()
                    || !key.getScope().get().toString().equals("Arrays")
                    || !key.getArguments().stream().allMatch(BinaryExprModifier::stableLocal)) return false;
        }
        return true;
    }

    @Override public void visit(BinaryExpr b, Void arg) {
        super.visit(b, arg);
        if (literalConcat(b)) return;
        BinaryExpr.Operator op = b.getOperator();
        if (op == BinaryExpr.Operator.PLUS || op == BinaryExpr.Operator.MULTIPLY) {
            Expression left = b.getLeft();
            b.setLeft(b.getRight());
            b.setRight(left);
        } else if (op == BinaryExpr.Operator.MINUS) {
            b.setOperator(BinaryExpr.Operator.PLUS);
            b.setRight(new UnaryExpr(b.getRight(), UnaryExpr.Operator.MINUS));
        } else if (op == BinaryExpr.Operator.DIVIDE) {
            // Only the historical candidate probe reaches this branch. Such cases
            // are rejected before materializing any selected combination.
            b.setOperator(BinaryExpr.Operator.MULTIPLY);
            b.setRight(new EnclosedExpr(new BinaryExpr(new IntegerLiteralExpr("1"),
                    b.getRight().clone(), BinaryExpr.Operator.DIVIDE)));
        }
    }
}
