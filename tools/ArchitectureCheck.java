import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;

import javax.lang.model.element.Modifier;
import javax.tools.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Parse production Java without compiling the application or loading annotation processors. */
public class ArchitectureCheck {
    private static final String ROOT = "org.klkt.klktaccouting.";
    private static final String SOURCES = "src/main/java/";
    private static final JavaCompiler COMPILER = ToolProvider.getSystemJavaCompiler();

    public static void main(String[] args) throws Exception {
        boolean all = Arrays.equals(args, new String[]{"--all"});
        if (!(all || args.length == 0 || (args.length == 2 && args[0].equals("--base")))) {
            throw new IllegalArgumentException("Usage: java tools/ArchitectureCheck.java [--base REF | --all]");
        }
        if (!git("rev-parse", "--show-prefix").isBlank() || !Files.isDirectory(Path.of(SOURCES))) {
            throw new IllegalStateException("Run from the backend Git root.");
        }
        String base = all ? null : git("rev-parse", "--verify", "--end-of-options",
                (args.length == 0 ? "HEAD" : args[1]) + "^{commit}").strip();
        Set<String> files = new TreeSet<>();
        if (all) {
            files.addAll(paths("ls-files", "-z", "--cached", "--", SOURCES));
        } else {
            files.addAll(paths("diff", "--no-renames", "--name-only", "-z", base, "--", SOURCES));
        }
        files.addAll(paths("ls-files", "-z", "--others", "--exclude-standard", "--", SOURCES));
        files.removeIf(file -> !file.endsWith(".java") || !Files.exists(Path.of(file)));

        Set<String> original = all || files.isEmpty() ? Set.of()
                : paths("ls-tree", "-r", "-z", "--name-only", base, "--", SOURCES);
        int errors = 0;
        for (String file : files) {
            // Count duplicates so copying an existing violation in the same method still fails.
            Map<Key, Integer> debt = new HashMap<>();
            if (original.contains(file)) {
                for (Finding old : scan(file, git("show", base + ":" + file))) {
                    debt.merge(old.key(), 1, Integer::sum);
                }
            }
            if (Files.isSymbolicLink(Path.of(file))) {
                throw new IOException("Expected regular Java source: " + file);
            }
            for (Finding finding : scan(file, Files.readString(Path.of(file)))) {
                if (debt.merge(finding.key(), -1, Integer::sum) < 0) {
                    System.err.printf("%s:%d [%s] %s%n", file, finding.line(),
                            finding.key().rule(), finding.message());
                    errors++;
                }
            }
        }
        System.out.printf("Architecture: %d Java file(s), %d violation(s) against %s.%n",
                files.size(), errors, all ? "all production sources" : base);
        if (errors > 0) System.exit(1);
    }

    private static String git(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        byte[] output = process.getInputStream().readAllBytes();
        if (process.waitFor() != 0) throw new IOException("Git failed: " + args[0]);
        return new String(output, UTF_8);
    }

    private static Set<String> paths(String... args) throws Exception {
        return new HashSet<>(Arrays.asList(git(args).split("\0")));
    }

    private record Key(String scope, String rule, String evidence) {}
    private record Finding(Key key, long line, String message) {}

    private static List<Finding> scan(String path, String source) throws IOException {
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var input = new SimpleJavaFileObject(URI.create("string:///Input.java"), JavaFileObject.Kind.SOURCE) {
            public CharSequence getCharContent(boolean ignoreEncodingErrors) { return source; }
        };
        try (var manager = COMPILER.getStandardFileManager(diagnostics, Locale.ROOT, UTF_8)) {
            var task = (JavacTask) COMPILER.getTask(null, manager, diagnostics,
                    List.of("--release", "17", "-proc:none"), null, List.of(input));
            var unit = task.parse().iterator().next();
            for (var diagnostic : diagnostics.getDiagnostics()) {
                if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                    throw new IOException(path + ":" + diagnostic.getLineNumber() + " " + diagnostic.getCode());
                }
            }
            var rules = new Rules(unit, Trees.instance(task).getSourcePositions());
            rules.scan(unit, null);
            return rules.findings;
        }
    }

    private static class Rules extends TreeScanner<Void, Void> {
        private static final Pattern SQL = Pattern.compile(
                "(?is)\\b(?:select\\s+(?:[\\w.\"*?(]+|$)|insert\\s+into\\b|delete\\s+from\\b"
                + "|update\\s+[\\w.\"]+\\s+set\\b|merge\\s+into\\b|(?:create|alter|drop|truncate)\\s+"
                + "(?:table|view|function|procedure|schema|index)\\b|call\\s+[\\w.\"]+\\s*\\()");
        private static final Pattern PROCEDURE = Pattern.compile("[a-zA-Z_]\\w*\\.[a-zA-Z_]\\w*");
        private static final Set<String> JDBC = Set.of("JdbcTemplate", "NamedParameterJdbcTemplate",
                "JdbcClient", "DataSource", "DriverManager", "Connection", "Statement", "PreparedStatement",
                "CallableStatement", "ResultSet", "EntityManager", "JpaRepository", "CrudRepository",
                "PostgresExecutor", "AbstractDatabaseExecutor", "MysqlExecutor", "OracleExecutor");
        private static final Set<String> HTTP = Set.of("HttpServletRequest", "HttpServletResponse",
                "HttpSession", "HttpStatus", "ResponseEntity", "ResponseStatusException", "ServletRequest");
        private final CompilationUnitTree unit;
        private final SourcePositions positions;
        private final List<Finding> findings = new ArrayList<>();
        private final String pkg;
        private final boolean core;
        private final Map<String, String> importedLayers = new HashMap<>();
        private String layer = "";
        private String scope = "";
        private Set<String> constants = Set.of();
        private Map<String, String> fields = Map.of();

        Rules(CompilationUnitTree unit, SourcePositions positions) {
            this.unit = unit;
            this.positions = positions;
            pkg = Objects.toString(unit.getPackageName(), "");
            core = pkg.equals(ROOT + "core.database") || pkg.startsWith(ROOT + "core.database.");
        }

        private void flag(Tree tree, String rule, String evidence, String message) {
            long pos = positions.getStartPosition(unit, tree);
            findings.add(new Finding(new Key(scope, rule, evidence), unit.getLineMap().getLineNumber(pos), message));
        }

        private static String simple(String name) {
            return name.substring(name.lastIndexOf('.') + 1);
        }

        private static boolean annotated(ModifiersTree modifiers, String annotation) {
            return modifiers.getAnnotations().stream()
                    .anyMatch(a -> simple(a.getAnnotationType().toString()).equals(annotation));
        }

        private String role(ClassTree type) {
            String name = type.getSimpleName().toString();
            for (String suffix : List.of("Controller", "Service", "Repository")) {
                if (name.endsWith(suffix) || annotated(type.getModifiers(), suffix)
                        || (suffix.equals("Controller") && annotated(type.getModifiers(), "RestController"))) {
                    return suffix.toLowerCase(Locale.ROOT);
                }
            }
            for (String group : List.of("controller", "service", "repository")) {
                if (pkg.startsWith(ROOT + group + ".")) return group;
            }
            return layer;
        }

        public Void visitClass(ClassTree type, Void unused) {
            String previousLayer = layer;
            String previousScope = scope;
            Set<String> previousConstants = constants;
            Map<String, String> previousFields = fields;
            layer = role(type);
            String name = type.getSimpleName().toString();
            scope += "." + name;
            if (!layer.isEmpty() && !pkg.startsWith(ROOT + layer + ".")) {
                flag(type, "PACKAGE", pkg + layer, "Move to " + ROOT + layer + ".<domain>.");
            } else if (pkg.matches(Pattern.quote(ROOT) + "(purchase|commerce|portal)(\\..*)?")) {
                flag(type, "PACKAGE", pkg, "Use layer-first packages instead of legacy feature packages.");
            }
            if (!core && (type.getKind() == Tree.Kind.RECORD || name.matches(".*(DTO|Dto|Request|Response)$"))) {
                flag(type, "DTO", name, "Use Jackson JsonNode for business data.");
            }
            constants = new HashSet<>();
            fields = new HashMap<>();
            for (Tree member : type.getMembers()) {
                if (!(member instanceof VariableTree field)) continue;
                fields.put(field.getName().toString(), simple(field.getType().toString()));
                if (field.getModifiers().getFlags().containsAll(Set.of(Modifier.STATIC, Modifier.FINAL))
                        && procedureLiteral(field.getInitializer())) {
                    constants.add(field.getName().toString());
                }
            }
            super.visitClass(type, unused);
            fields = previousFields;
            constants = previousConstants;
            layer = previousLayer;
            scope = previousScope;
            return null;
        }

        private boolean isJson(Tree type) {
            return type.toString().equals("JsonNode") || type.toString().equals("com.fasterxml.jackson.databind.JsonNode");
        }

        public Void visitMethod(MethodTree method, Void unused) {
            String previousScope = scope;
            scope += "#" + method.getName();
            var params = method.getParameters();
            var result = method.getReturnType();
            if (result != null && layer.equals("controller")
                    && result.toString().matches(".*\\b(Map|List|Object|\\w+Dto|\\w+DTO|\\w+Response)\\b.*")) {
                flag(method, "JSON", result.toString(), "Return JSON payloads as JsonNode or ResponseEntity<JsonNode>.");
            }
            if (result != null && (layer.equals("service") || layer.equals("repository"))
                    && !method.getModifiers().getFlags().contains(Modifier.PRIVATE)
                    && (!isJson(result) || params.isEmpty() || params.stream().anyMatch(p -> !isJson(p.getType())))) {
                String signature = result + params.stream().map(p -> p.getType().toString()).toList().toString();
                flag(method, "JSON", signature, "Expose JsonNode input and output on service/repository operations.");
            }
            for (var param : params) {
                if (annotated(param.getModifiers(), "RequestBody") && !isJson(param.getType())) {
                    flag(param, "JSON", param.getType().toString(), "Use JsonNode for the JSON request body.");
                }
            }
            super.visitMethod(method, unused);
            scope = previousScope;
            return null;
        }

        public Void visitAnnotation(AnnotationTree annotation, Void unused) {
            String name = simple(annotation.getAnnotationType().toString());
            if (name.equals("Transactional") && !layer.equals("service") && !core) {
                flag(annotation, "TX", name, "Own business transactions in the service.");
            }
            if (Set.of("Query", "NativeQuery", "NamedQuery", "NamedNativeQuery").contains(name)) {
                flag(annotation, "SQL", annotation.toString(), "Move queries into versioned procedures.");
            }
            return scan(annotation.getArguments(), unused);
        }

        public Void visitLiteral(LiteralTree literal, Void unused) {
            if (literal.getValue() instanceof String value && SQL.matcher(value).find()) {
                flag(literal, "SQL", value, "Move business SQL into a PostgreSQL procedure.");
            }
            return null;
        }

        private static boolean procedureLiteral(Tree tree) {
            return tree instanceof LiteralTree literal && literal.getValue() instanceof String name
                    && PROCEDURE.matcher(name).matches();
        }

        public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
            String method = simple(call.getMethodSelect().toString());
            if (call.getMethodSelect() instanceof MemberSelectTree select) {
                String field = simple(select.getExpression().toString());
                if (fields.containsKey(field)) dependency(call, fields.get(field));
            }
            if (!core && (method.startsWith("executeQuery") || method.equals("executeNonQuery")
                    || Set.of("prepareStatement", "prepareCall", "createNativeQuery", "createQuery",
                            "queryForObject", "queryForList", "batchUpdate").contains(method))) {
                flag(call, "SQL", call.toString(), "Use IDatabaseExecutor procedure methods in Repository.");
            }
            if (!core && method.startsWith("executeProcedure")) {
                if (!layer.equals("repository")) {
                    flag(call, "EXECUTOR", call.toString(), "Only Repository may invoke procedures.");
                }
                var args = call.getArguments();
                if (args.isEmpty() || !(procedureLiteral(args.get(0))
                        || (args.get(0) instanceof IdentifierTree id && constants.contains(id.getName().toString())))) {
                    flag(call, "PROCEDURE", call.toString(), "Use a fixed schema.procedure literal or local class constant.");
                }
            }
            return super.visitMethodInvocation(call, unused);
        }

        public Void visitImport(ImportTree tree, Void unused) {
            String type = tree.getQualifiedIdentifier().toString();
            for (String group : List.of("controller", "service", "repository")) {
                if (type.startsWith(ROOT + group + ".")) importedLayers.put(simple(type), group);
            }
            if (simple(type).equals("JsonNode") && !type.equals("com.fasterxml.jackson.databind.JsonNode")) {
                flag(tree, "JSON", type, "Use com.fasterxml.jackson.databind.JsonNode.");
            }
            return null;
        }

        private void dependency(Tree tree, String name) {
            if (core || name.isEmpty() || !Character.isUpperCase(name.charAt(0))) return;
            if (JDBC.contains(name)) {
                flag(tree, "JDBC", name, "Only core.database owns JDBC and connection details.");
            }
            if (name.equals("IDatabaseExecutor") && !layer.equals("repository")) {
                flag(tree, "EXECUTOR", name, "Only Repository may depend on IDatabaseExecutor.");
            }
            if ((layer.equals("service") || layer.equals("repository")) && HTTP.contains(name)) {
                flag(tree, "HTTP", name, "Keep HTTP types in Controller.");
            }
            String group = importedLayers.getOrDefault(name, "");
            if (name.endsWith("Controller") || group.equals("controller")
                    || ((name.endsWith("Repository") || group.equals("repository")) && !layer.equals("service"))
                    || ((name.endsWith("Service") || group.equals("service")) && layer.equals("repository"))) {
                flag(tree, "LAYER", name, "Follow Controller -> Service -> Repository. Check dependency " + name + ".");
            }
        }

        public Void visitIdentifier(IdentifierTree id, Void unused) {
            dependency(id, id.getName().toString());
            return null;
        }

        public Void visitMemberSelect(MemberSelectTree select, Void unused) {
            dependency(select, select.getIdentifier().toString());
            return super.visitMemberSelect(select, unused);
        }
    }
}
