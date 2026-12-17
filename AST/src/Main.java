import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ast.CompilationUnit;
import java.util.StringJoiner;

public class Main {
    public static void main(String[] args) {
        if (args.length < 2) {
            System.out.println("Usage: java Main '<java_code_as_string>' '<perturbation_sequence>'");
            return;
        }
        String javaCode = args[0];
        String[] perturbations = args[1].split(",");

        JavaParser parser = new JavaParser();
        ParseResult<CompilationUnit> parseResult = parser.parse(javaCode);
        if (parseResult.isSuccessful() && parseResult.getResult().isPresent()) {
            CompilationUnit compilationUnit = parseResult.getResult().get();
            PerturbationManager perturbationManager = new PerturbationManager();

            // The original single-rule probes establish the candidate list before sampling.
            // Filter a sampled sequence as a whole, always on the unmodified input.
            if (args[1].equals("--screen")) {
                StringJoiner blocked = new StringJoiner(",");
                for (int id = 1; id <= 9; id++) {
                    if (!applicable(compilationUnit, id)) blocked.add(Integer.toString(id));
                }
                System.out.println("Blocked: " + blocked);
                return;
            }
            boolean probe = args.length == 3 && args[2].equals("--probe") && perturbations.length == 1;
            if (!probe) {
                for (String token : perturbations) {
                    if (!applicable(compilationUnit, Integer.parseInt(token.trim()))) {
                        System.out.println("Ineligible sequence.");
                        return;
                    }
                }
            }

            boolean wasModified = false;
            for (String perturbation : perturbations) {
                int perturbationId = Integer.parseInt(perturbation.trim());
                wasModified |= applyPerturbation(perturbationManager, perturbationId, compilationUnit);
            }

            if (wasModified) {
                System.out.println("---START OF CODE---");
                System.out.println(compilationUnit.toString());
                System.out.println("---END OF CODE---");
            } else {
                System.out.println("No modifications were applied.");
            }
        } else {
            System.out.println("Error parsing the code.");
        }
    }

    // File IDs differ from paper numbering: 4/5/6/7/8 are MR3/MR4/MR8/MR9/MR5.
    private static boolean applicable(CompilationUnit unit, int id) {
        switch (id) {
            case 4: return AssignExprModifier.applicable(unit);
            case 5: return SimpleConditionTransformer.applicable(unit);
            case 6: return VariableDeclarationHoister.applicable(unit);
            case 7: return ForToWhileLoopModifier.applicable(unit);
            case 8: return BinaryExprModifier.applicable(unit);
            default: return id >= 1 && id <= 9;
        }
    }

    private static boolean applyPerturbation(PerturbationManager manager, int perturbationId, CompilationUnit compilationUnit) {
        switch (perturbationId) {
            case 1: return manager.applyPerturbation1(compilationUnit);
            case 2: return manager.applyPerturbation2(compilationUnit);
            case 3: return manager.applyPerturbation3(compilationUnit);
            case 4: return manager.applyPerturbation4(compilationUnit);
            case 5: return manager.applyPerturbation5(compilationUnit);
            case 6: return manager.applyPerturbation6(compilationUnit);
            case 7: return manager.applyPerturbation7(compilationUnit);
            case 8: return manager.applyPerturbation8(compilationUnit);
            case 9: return manager.applyPerturbation9(compilationUnit);
            default: System.out.println("Invalid perturbation ID: " + perturbationId); return false;
        }
    }
}
