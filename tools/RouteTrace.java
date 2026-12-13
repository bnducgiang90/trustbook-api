import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.tools.ToolProvider;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Parse the working sources without starting Spring or running annotation processors. */
public class RouteTrace {
    static final Pattern PATH=Pattern.compile("\"([^\"]*)\"");
    static String arg(AnnotationTree annotation,String key) {
        for (var arg:annotation.getArguments()) {
            String value=arg.toString();
            if (arg instanceof AssignmentTree named) {
                if (!named.getVariable().toString().equals(key)) continue;
                value=named.getExpression().toString();
            } else if (!key.equals("value")) continue;
            var match=PATH.matcher(value);
            if (match.find()) return match.group(1);
        }
        return "";
    }

    static String simple(String type) {
        return type.substring(type.lastIndexOf('.')+1);
    }

    static boolean tx(ModifiersTree modifiers) {
        return modifiers.getAnnotations().stream().anyMatch(a->a.getAnnotationType().toString().endsWith("Transactional"));
    }

    static void inspect(CompilationUnitTree unit,ClassTree type) {
        String name=type.getSimpleName().toString();
        var fields=new HashMap<String,String>();
        var constants=new HashMap<String,String>();
        String prefix="";
        for (var a:type.getModifiers().getAnnotations())
            if (a.getAnnotationType().toString().equals("RequestMapping")) prefix=arg(a,"value");
        for (var member:type.getMembers()) if (member instanceof VariableTree v) {
            fields.put(v.getName().toString(),simple(v.getType().toString()));
            if (v.getInitializer() instanceof LiteralTree value) constants.put(v.getName().toString(),String.valueOf(value.getValue()));
        }
        for (var member:type.getMembers()) if (member instanceof MethodTree method && method.getBody()!=null) {
            String id=name+"."+method.getName();
            String route="";
            for (var a:method.getModifiers().getAnnotations()) {
                String kind=a.getAnnotationType().toString();
                if (kind.equals("Scheduled")) route="SCHEDULED "+method.getName();
                if (kind.matches("(Get|Post|Put|Delete|Patch)Mapping")) {
                    String params=arg(a,"params");
                    route=kind.replace("Mapping","").toUpperCase(Locale.ROOT)+" "+prefix+arg(a,"value")+(params.isEmpty()?"":"?"+params);
                }
            }
            var calls=new TreeSet<String>();
            var procs=new TreeSet<String>();
            var roles=new TreeSet<String>();
            new TreeScanner<Void,Void>() {
                void call(String receiver,String function) {
                    String target=receiver.replace("this.","");
                    if (target.equals("this") || target.isEmpty()) target=name;
                    else target=fields.getOrDefault(target,target);
                    if (target.matches("[A-Z]\\w*")) calls.add(target+"."+function);
                }
                @Override public Void visitMethodInvocation(MethodInvocationTree tree,Void unused) {
                    var select=tree.getMethodSelect();
                    if (select instanceof MemberSelectTree m) {
                        String fn=m.getIdentifier().toString();
                        call(m.getExpression().toString(),fn);
                        if (fn.startsWith("executeProcedure") && !tree.getArguments().isEmpty()) {
                            var arg=tree.getArguments().get(0);
                            procs.add(arg instanceof LiteralTree literal ? literal.getValue().toString() : constants.getOrDefault(arg.toString(),"?"));
                        }
                        if (fn.equals("require") && m.getExpression().toString().equals("ops")) {
                            for (var arg:tree.getArguments()) if (arg instanceof LiteralTree || arg.toString().equals("ANY")) roles.add(arg.toString().replace("\"",""));
                        }
                    } else call("",select.toString());
                    return super.visitMethodInvocation(tree,unused);
                }
                @Override public Void visitMemberReference(MemberReferenceTree tree,Void unused) {
                    call(tree.getQualifierExpression().toString(),tree.getName().toString());
                    return super.visitMemberReference(tree,unused);
                }
            }.scan(method.getBody(),null);
            System.out.println(String.join("\t",id,unit.getPackageName().toString().replace("org.klkt.klktaccouting.",""),
                    route,Boolean.toString(tx(type.getModifiers()) || tx(method.getModifiers())),
                    String.join(",",calls),String.join(",",procs),String.join(",",roles)));
        }
    }

    public static void main(String[] args) throws Exception {
        var javac=ToolProvider.getSystemJavaCompiler();
        try (var files=Files.walk(Path.of("src/main/java")); var manager=javac.getStandardFileManager(null,null,java.nio.charset.StandardCharsets.UTF_8)) {
            var sources=manager.getJavaFileObjectsFromPaths(files.filter(p->p.toString().endsWith(".java")).sorted().toList());
            var task=(JavacTask)javac.getTask(null,manager,null,List.of("-proc:none"),null,sources);
            for (var unit:task.parse()) for (var t:unit.getTypeDecls()) if (t instanceof ClassTree type) inspect(unit,type);
        }
    }
}
