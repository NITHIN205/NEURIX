import static org.objectweb.asm.Opcodes.*;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

/**
 * Ahead-of-time compiler: reads Java class files and writes one C file, which gcc turns into the kernel.
 *
 * There is no JVM in NEURIX. Starting from the entry points, this finds every method that can actually run,
 * and translates its bytecode one instruction at a time. Each JVM stack slot and local becomes a C variable.
 * Java's safety rules are kept: null, bounds, cast and division checks all throw real Java exceptions.
 * After every call the generated code tests the global `exc`, and jumps to the matching catch block if it is set.
 *
 * Not supported: float/double, reflection, synchronized, class literals.
 */
public class Aot {
    static final String VM = "neurix/vm/VM", STRING = "java/lang/String", OBJECT = "java/lang/Object";
    /** Java methods that assembly or runtime.h call by name. */
    static final String[][] ENTRY = {
        { "neurix/Kernel", "main", "(II)V", "kmain" },
        { "neurix/hw/Interrupts", "dispatch", "(I)I", "interrupt" },
        { "neurix/kernel/Scheduler", "entry", "()V", "task_entry" },
        { "neurix/vm/Heap", "collect", "(I)V", "gc_entry" },
    };
    record Method(ClassNode owner, MethodNode node, String c) { boolean isStatic() { return (node.access & ACC_STATIC) != 0; } }
    record Call(String owner, String name, String desc) {}

    static final Map<String, ClassNode> classes = new HashMap<>();
    static final Map<String, Method> methods = new LinkedHashMap<>();
    static final Deque<Method> todo = new ArrayDeque<>();
    static final Set<String> live = new LinkedHashSet<>();              // classes and array types that get created
    static final Set<Call> virtuals = new LinkedHashSet<>();
    static final Map<String, Integer> slots = new LinkedHashMap<>();    // dispatch table index per method signature
    static final Set<String> tested = new LinkedHashSet<>(), statics = new LinkedHashSet<>(), inits = new LinkedHashSet<>();
    static final Map<String, Integer> literals = new LinkedHashMap<>();
    static Path[] roots;
    static int lambdas;

    public static void main(String[] a) throws Exception {
        roots = new Path[a.length - 1];
        for (int i = 1; i < a.length; i++) roots[i - 1] = Path.of(a[i]);
        for (String[] e : ENTRY) reach(e[0], e[1], e[2]);
        for (String m : List.of("throwNull()V", "throwBounds(II)V", "throwDivide()V", "throwCast()V", "newObject(I)Ljava/lang/Object;",
                "newArray(II)Ljava/lang/Object;", "newArray2(IIII)Ljava/lang/Object;")) reach(VM, m.substring(0, m.indexOf('(')), m.substring(m.indexOf('(')));
        create(STRING); create("[B");
        explore();

        StringBuilder body = new StringBuilder();
        for (Method m : List.copyOf(methods.values())) if ((m.node.access & ACC_NATIVE) == 0) new Translator(m).emit(body);
        StringBuilder out = new StringBuilder("/* Generated from Java by tools/Aot.java. */\n#include \"runtime.h\"\n");
        List<String> ids = new ArrayList<>(live);
        for (String c : ids) out.append("static const u32 K_").append(mangle(c)).append("[];\n");
        for (Method m : methods.values()) if ((m.node.access & ACC_NATIVE) == 0) out.append(signature(m)).append(";\n");
        for (String t : tested) {                                       // one row of the subtype table per tested type
            out.append("static const u8 is_").append(mangle(t)).append("[] = {0");
            for (String c : ids) out.append(isSubtype(c, t) ? ",1" : ",0");
            out.append("};\n");
        }
        for (String s : statics) emitStatic(out, s);
        for (String c : inits) out.append("static u8 done_").append(mangle(c)).append("; static void init_").append(mangle(c)).append("(void);\n");
        StringBuilder tables = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) emitClass(tables, ids.get(i), i + 1);
        for (var e : literals.entrySet()) emitLiteral(out, e.getKey(), e.getValue());
        out.append(tables).append(body);
        for (String c : inits) {
            String m = mangle(c), up = nearestInit(load(c).superName);
            out.append("static void init_").append(m).append("(void) { done_").append(m).append(" = 1; ");
            if (up != null) out.append("if (!done_").append(mangle(up)).append(") init_").append(mangle(up)).append("(); ");
            out.append(method(c, "<clinit>", "()V").c).append("(); }\n");
        }
        out.append("static void THROW_NULL(void) { ").append(vm("throwNull", "()V")).append("(); }\nstatic void THROW_BOUNDS(int i, int n) { ").append(vm("throwBounds", "(II)V")).append("(i, n); }\n")
           .append("static void THROW_DIVIDE(void) { ").append(vm("throwDivide", "()V")).append("(); }\nstatic void THROW_CAST(void) { ").append(vm("throwCast", "()V")).append("(); }\n")
           .append("static R NEW_OBJECT(int k) { return ").append(vm("newObject", "(I)Ljava/lang/Object;")).append("(k); }\nstatic R NEW_ARRAY(int k, int n) { return ").append(vm("newArray", "(II)Ljava/lang/Object;")).append("(k, n); }\n")
           .append("static R NEW_ARRAY2(int k, int e, int n, int m) { return ").append(vm("newArray2", "(IIII)Ljava/lang/Object;")).append("(k, e, n, m); }\n");
        for (String[] e : ENTRY) {
            Type t = Type.getMethodType(e[2]); boolean isVoid = t.getReturnType() == Type.VOID_TYPE; int n = t.getArgumentTypes().length;
            out.append(isVoid ? "void " : "int ").append(e[3]).append(n == 0 ? "(void)" : n == 1 ? "(int a)" : "(int a, int b)").append(" { ")
               .append(isVoid ? "" : "return ").append(method(e[0], e[1], e[2]).c).append(n == 0 ? "()" : n == 1 ? "(a)" : "(a, b)").append("; }\n");
        }
        Files.writeString(Path.of(a[0]), out);
        System.out.println("aot: " + methods.size() + " methods, " + ids.size() + " types, " + slots.size() + " dispatch slots");
    }

    static String vm(String name, String desc) { return method(VM, name, desc).c; }

    // ---- loading and lookup ----

    static ClassNode load(String name) {
        return classes.computeIfAbsent(name, n -> {
            for (Path r : roots) {
                Path p = r.resolve(n + ".class");
                if (!Files.exists(p)) continue;
                try {
                    ClassNode c = new ClassNode();
                    new ClassReader(Files.readAllBytes(p)).accept(c, ClassReader.SKIP_DEBUG);
                    return c;
                } catch (IOException e) { throw new RuntimeException(e); }
            }
            throw new IllegalStateException("class is not in the NEURIX library: " + n);
        });
    }
    static ClassNode findOwner(String cls, String name, String desc) {  // superclasses first, then default methods
        for (String c = cls; c != null; c = load(c).superName) if (node(load(c), name, desc) != null) return load(c);
        for (String c = cls; c != null; c = load(c).superName)
            for (String i : load(c).interfaces) { ClassNode o = findOwner(i, name, desc); if (o != null) return o; }
        return null;
    }
    static MethodNode node(ClassNode c, String name, String desc) {
        for (MethodNode m : c.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m;
        return null;
    }
    static Method method(String cls, String name, String desc) {
        ClassNode o = findOwner(cls, name, desc);
        return o == null ? null : methods.get(o.name + "." + name + desc);
    }
    static Method reach(String cls, String name, String desc) {
        ClassNode o = findOwner(cls, name, desc);
        if (o == null) throw new IllegalStateException("method is not in the NEURIX library: " + cls + "." + name + desc);
        return methods.computeIfAbsent(o.name + "." + name + desc, k -> {
            Method m = new Method(o, node(o, name, desc), mangle(o.name.substring(o.name.lastIndexOf('/') + 1)) + "_" + name.replaceAll("\\W", "") + "_" + methods.size());
            todo.add(m);
            return m;
        });
    }
    static boolean isSubtype(String c, String t) {
        if (c.equals(t) || t.equals(OBJECT)) return true;
        if (c.startsWith("[")) {
            if (!t.startsWith("[")) return false;
            String x = c.substring(1), y = t.substring(1);
            boolean refs = x.length() > 1 && y.length() > 1;
            return refs && isSubtype(strip(x), strip(y));
        }
        if (t.startsWith("[")) return false;
        ClassNode n = load(c);
        for (String i : n.interfaces) if (isSubtype(i, t)) return true;
        return n.superName != null && isSubtype(n.superName, t);
    }
    static String strip(String d) { return d.startsWith("L") ? d.substring(1, d.length() - 1) : d; }
    static String arrayOf(String elem) { return elem.startsWith("[") ? "[" + elem : "[L" + elem + ";"; }
    static String mangle(String s) { return s.replace("_", "_1").replace("[", "A_").replace(";", "").replace("$", "_S").replace('/', '_'); }
    static String nearestInit(String c) {
        for (; c != null; c = load(c).superName) if (node(load(c), "<clinit>", "()V") != null) return c;
        return null;
    }

    // ---- which code can run ----

    static void create(String c) { live.add(c); }
    static void touch(String c) { String i = nearestInit(c); if (i != null && inits.add(i)) { reach(i, "<clinit>", "()V"); touch(load(i).superName == null ? OBJECT : load(i).superName); } }

    static void explore() {
        for (int before = -1; before != methods.size() + live.size() + virtuals.size();) {
            before = methods.size() + live.size() + virtuals.size();
            while (!todo.isEmpty()) scan(todo.poll());
            for (Call v : List.copyOf(virtuals)) for (String c : List.copyOf(live)) {
                String k = c.startsWith("[") ? OBJECT : c;
                if (isSubtype(k, v.owner)) reach(k, v.name, v.desc);
            }
        }
    }
    static void scan(Method m) {
        if ((m.node.access & ACC_ABSTRACT) != 0) throw new IllegalStateException("abstract method called directly: " + m.c);
        for (AbstractInsnNode i = m.node.instructions.getFirst(); i != null; i = i.getNext()) {
            if (i instanceof InvokeDynamicInsnNode d) i = lowerDynamic(m, d);
            if (i instanceof MethodInsnNode c) {
                if (c.owner.startsWith("[")) { reach(VM, "cloneArray", "(Ljava/lang/Object;)Ljava/lang/Object;"); continue; }
                if (c.getOpcode() == INVOKESTATIC) touch(c.owner);
                if (c.getOpcode() == INVOKESTATIC || c.getOpcode() == INVOKESPECIAL) reach(c.owner, c.name, c.desc);
                else virtuals.add(new Call(c.owner, c.name, c.desc));
            } else if (i instanceof TypeInsnNode t) {
                if (t.getOpcode() == NEW) { create(t.desc); touch(t.desc); }
                else if (t.getOpcode() == ANEWARRAY) create(arrayOf(t.desc));
                else tested.add(t.desc);
            } else if (i instanceof FieldInsnNode f) {
                if (f.getOpcode() == GETSTATIC || f.getOpcode() == PUTSTATIC) { String o = fieldOwner(f.owner, f.name).name; statics.add(o + "." + f.name); touch(o); }
            } else if (i instanceof IntInsnNode n && n.getOpcode() == NEWARRAY) create("[" + PRIM[n.operand - 4]);
            else if (i instanceof MultiANewArrayInsnNode n) { create(n.desc); create(n.desc.substring(1)); }
            else if (i instanceof LdcInsnNode l) {
                if (l.cst instanceof String s) literal(s);
                else if (!(l.cst instanceof Integer || l.cst instanceof Long)) throw new IllegalStateException("unsupported constant " + l.cst + " in " + m.c);
            }
        }
        for (TryCatchBlockNode t : m.node.tryCatchBlocks) if (t.type != null) tested.add(t.type);
    }
    static final String[] PRIM = { "Z", "C", "F", "D", "B", "S", "I", "J" };
    static int literal(String s) { return literals.computeIfAbsent(s, k -> literals.size()); }
    static ClassNode fieldOwner(String cls, String name) {
        for (String c = cls; c != null; c = load(c).superName) {
            for (FieldNode f : load(c).fields) if (f.name.equals(name)) return load(c);
            for (String i : load(c).interfaces) { ClassNode o = fieldOwner(i, name); if (o != null) return o; }
        }
        return null;
    }

    /** Turns a lambda or method reference into an ordinary class with one field per captured value. */
    static AbstractInsnNode lowerDynamic(Method m, InvokeDynamicInsnNode d) {
        AbstractInsnNode call;
        if (!d.bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory")) {       // records' toString and friends
            InsnList l = new InsnList();
            Type[] args = Type.getArgumentTypes(d.desc);
            for (int i = args.length; i-- > 0;) l.add(new InsnNode(args[i].getSize() == 2 ? POP2 : POP));
            Type r = Type.getReturnType(d.desc);
            AbstractInsnNode first = l.getFirst();
            AbstractInsnNode v = r.getSort() == Type.OBJECT ? new LdcInsnNode(m.owner.name.replace('/', '.')) : new InsnNode(ICONST_0);
            l.add(v);
            m.node.instructions.insertBefore(d, l); m.node.instructions.remove(d);
            return first != null ? first : v;
        }
        Type[] caps = Type.getArgumentTypes(d.desc); Type iface = Type.getReturnType(d.desc), sam = (Type) d.bsmArgs[0], inst = (Type) d.bsmArgs[2];
        Handle h = (Handle) d.bsmArgs[1];
        ClassNode c = new ClassNode();
        c.name = m.owner.name + "$Lambda" + lambdas++; c.superName = OBJECT; c.interfaces = List.of(iface.getInternalName());
        MethodNode ctor = new MethodNode(ACC_PUBLIC, "<init>", Type.getMethodDescriptor(Type.VOID_TYPE, caps), null, null);
        ctor.visitVarInsn(ALOAD, 0); ctor.visitMethodInsn(INVOKESPECIAL, OBJECT, "<init>", "()V", false);
        MethodNode make = new MethodNode(ACC_PUBLIC | ACC_STATIC, "make", d.desc, null, null);
        make.visitTypeInsn(NEW, c.name); make.visitInsn(DUP);
        MethodNode run = new MethodNode(ACC_PUBLIC, d.name, sam.getDescriptor(), null, null);
        boolean construct = h.getTag() == H_NEWINVOKESPECIAL;
        if (construct) { run.visitTypeInsn(NEW, h.getOwner()); run.visitInsn(DUP); }
        int at = 0;
        for (int i = 0; i < caps.length; i++) {
            c.fields.add(new FieldNode(ACC_FINAL, "c" + i, caps[i].getDescriptor(), null, null));
            ctor.visitVarInsn(ALOAD, 0); ctor.visitVarInsn(caps[i].getOpcode(ILOAD), at + 1); ctor.visitFieldInsn(PUTFIELD, c.name, "c" + i, caps[i].getDescriptor());
            make.visitVarInsn(caps[i].getOpcode(ILOAD), at);
            run.visitVarInsn(ALOAD, 0); run.visitFieldInsn(GETFIELD, c.name, "c" + i, caps[i].getDescriptor());
            at += caps[i].getSize();
        }
        ctor.visitInsn(RETURN);
        make.visitMethodInsn(INVOKESPECIAL, c.name, "<init>", ctor.desc, false); make.visitInsn(ARETURN);
        int n = 1;
        for (Type t : inst.getArgumentTypes()) { run.visitVarInsn(t.getOpcode(ILOAD), n); n += t.getSize(); }
        int op = switch (h.getTag()) { case H_INVOKESTATIC -> INVOKESTATIC; case H_INVOKEVIRTUAL -> INVOKEVIRTUAL; case H_INVOKEINTERFACE -> INVOKEINTERFACE; default -> INVOKESPECIAL; };
        run.visitMethodInsn(op, h.getOwner(), h.getName(), h.getDesc(), h.isInterface());
        Type got = construct ? Type.getObjectType(h.getOwner()) : Type.getReturnType(h.getDesc()), want = sam.getReturnType();
        if (want == Type.VOID_TYPE && got != Type.VOID_TYPE) run.visitInsn(got.getSize() == 2 ? POP2 : POP);
        run.visitInsn(want.getOpcode(IRETURN));
        for (MethodNode x : List.of(ctor, make, run)) { x.maxStack = 24; x.maxLocals = 24; c.methods.add(x); }
        classes.put(c.name, c);
        call = new MethodInsnNode(INVOKESTATIC, c.name, "make", d.desc, false);
        m.node.instructions.set(d, call);
        return call;
    }

    // ---- data layout ----

    static char kind(Type t) { return switch (t.getSort()) { case Type.LONG -> 'l'; case Type.OBJECT, Type.ARRAY -> 'a'; case Type.VOID -> 'v';
        case Type.FLOAT, Type.DOUBLE -> throw new IllegalStateException("floating point is not supported"); default -> 'i'; }; }
    static String ctype(char k) { return k == 'l' ? "s64" : k == 'a' ? "R" : k == 'v' ? "void" : "int"; }
    static String signature(Method m) {
        StringBuilder s = new StringBuilder("static ").append(ctype(kind(Type.getReturnType(m.node.desc)))).append(' ').append(m.c).append('(');
        int n = 0; String sep = "";
        if (!m.isStatic()) { s.append("R l0a"); n = 1; sep = ", "; }
        for (Type t : Type.getArgumentTypes(m.node.desc)) { s.append(sep).append(ctype(kind(t))).append(" l").append(n).append(kind(t)); n += t.getSize(); sep = ", "; }
        return s.append(sep.isEmpty() ? "void)" : ")").toString();
    }
    /** Every object starts with a class pointer and a size word; fields follow, superclass first. */
    static int layout(String cls, Map<String, Integer> at, List<Integer> refs) {
        ClassNode c = load(cls);
        int off = c.superName == null ? 8 : layout(c.superName, at, refs);
        for (FieldNode f : c.fields) if ((f.access & ACC_STATIC) == 0) {
            char k = kind(Type.getType(f.desc));
            at.put(c.name + "." + f.name, off);
            if (k == 'a') refs.add(off);
            off += k == 'l' ? 8 : 4;
        }
        return off;
    }
    static final Map<String, Map<String, Integer>> layouts = new HashMap<>();
    static int offset(String cls, String field) {
        return layouts.computeIfAbsent(cls, c -> { Map<String, Integer> m = new HashMap<>(); layout(c, m, new ArrayList<>()); return m; }).get(fieldOwner(cls, field).name + "." + field);
    }
    static void emitStatic(StringBuilder o, String s) {
        int dot = s.lastIndexOf('.'); FieldNode f = load(s.substring(0, dot)).fields.stream().filter(x -> x.name.equals(s.substring(dot + 1))).findFirst().get();
        char k = kind(Type.getType(f.desc));
        o.append("static ").append((f.access & ACC_VOLATILE) != 0 ? "volatile " : "").append(ctype(k)).append(k == 'a' ? " __attribute__((section(\"jroots\"))) " : " ").append(staticName(s));
        if (f.value instanceof Integer || f.value instanceof Long) o.append(" = ").append(number(((Number) f.value).longValue(), k));
        else if (k == 'a') o.append(" = 0");
        o.append(";\n");
    }
    static String staticName(String s) { int d = s.lastIndexOf('.'); return "S_" + mangle(s.substring(0, d)) + "__" + mangle(s.substring(d + 1)); }
    static String number(long v, char k) { return k == 'l' ? "(s64)" + Long.toUnsignedString(v) + "ull" : "(int)" + (v & 0xffffffffL) + "u"; }
    /** Class record: id, kind (0 object, 1 primitive array, 2 reference array), size, element shift, reference offsets, name, dispatch table. */
    static void emitClass(StringBuilder o, String c, int id) {
        String m = mangle(c); boolean arr = c.startsWith("["); int size = 12, shift = 0, k = 0; List<Integer> refs = new ArrayList<>();
        if (arr) { char e = c.charAt(1); k = e == 'L' || e == '[' ? 2 : 1; shift = "ZB".indexOf(e) >= 0 ? 0 : "CS".indexOf(e) >= 0 ? 1 : e == 'J' ? 3 : 2; }
        else size = layout(c, new HashMap<>(), refs);
        if (!refs.isEmpty()) { o.append("static const int refs_").append(m).append("[] = {"); for (int r : refs) o.append(r).append(','); o.append("};\n"); }
        o.append("static const u32 K_").append(m).append("[] = {").append(id).append(',').append(k).append(',').append(size).append(',').append(shift).append(',').append(refs.size()).append(',')
         .append(refs.isEmpty() ? "0" : "(u32)refs_" + m).append(",(u32)&lit").append(literal(c.replace('/', '.')));
        for (String s : slots.keySet()) {
            int p = s.indexOf('('); Method t = method(arr ? OBJECT : c, s.substring(0, p), s.substring(p));
            o.append(',').append(t == null || (t.node.access & ACC_ABSTRACT) != 0 ? "0" : "(u32)" + t.c);
        }
        o.append("};\n");
    }
    static void emitLiteral(StringBuilder o, String s, int n) {
        o.append("static struct { const u32 *k; u32 z; int len; u8 d[").append(Math.max(1, s.length())).append("]; } bytes").append(n).append(" = { K_").append(mangle("[B")).append(", 0, ").append(s.length()).append(", {");
        for (char ch : s.toCharArray()) { if (ch > 255) throw new IllegalStateException("only Latin-1 text is supported: " + s); o.append((int) ch).append(','); }
        o.append("0} };\n".replace("0}", s.isEmpty() ? "0}" : "}")).append("static struct { const u32 *k; u32 z; void *v; } lit").append(n).append(" = { K_").append(mangle(STRING)).append(", 0, &bytes").append(n).append(" };\n");
    }

    // ---- bytecode to C ----

    static class Translator {
        final Method m; final MethodNode n; final StringBuilder o = new StringBuilder(); final Set<String> vars = new TreeSet<>();
        final Map<LabelNode, String> labels = new HashMap<>(); final Map<String, Integer> handlers = new LinkedHashMap<>(); final Map<String, List<TryCatchBlockNode>> handlerOf = new HashMap<>();
        Frame<BasicValue> f; int sp; String fail; boolean failUsed;
        Translator(Method m) { this.m = m; n = m.node; }

        String label(LabelNode l) { return labels.computeIfAbsent(l, k -> "L" + labels.size()); }
        String v(String s) { vars.add(s); return s; }
        char type(int p) { BasicValue b = f.getStack(p); return b.getType() == null ? 'a' : kind(b.getType()); }
        /** Stack slot p, where 0 is the bottom. */
        String s(int p, char k) { return v("s" + p + k); }
        String s(int p) { return s(p, type(p)); }
        String l(int i, char k) { return v("l" + i + k); }
        void w(String x) { o.append("  ").append(x).append('\n'); }
        void set(int p, char k, String x) { w(s(p, k) + " = " + x + ";"); }
        void check() { w("if (UNLIKELY(exc)) " + fail()); }
        String fail() { failUsed = true; return fail; }
        void nonNull(String p) { w("if (UNLIKELY(!" + p + ")) { THROW_NULL(); " + fail() + " }"); }
        void init(String cls) {
            String i = nearestInit(cls);
            if (i == null || isSubtype(m.owner.name, i)) return;
            w("if (UNLIKELY(!done_" + mangle(i) + ")) { init_" + mangle(i) + "(); if (exc) " + fail() + " }");
        }

        void emit(StringBuilder out) throws AnalyzerException {
            Frame<BasicValue>[] frames = new Analyzer<>(new BasicInterpreter()).analyze(m.owner.name, n);
            AbstractInsnNode[] code = n.instructions.toArray();
            for (int i = 0; i < code.length; i++) {
                if (code[i] instanceof LabelNode l) { o.append(label(l)).append(":;\n"); continue; }
                if (frames[i] == null || code[i].getOpcode() < 0) continue;
                f = frames[i]; sp = f.getStackSize();
                fail = "goto " + failLabel(i) + ";";
                try { one(code[i]); } catch (IllegalStateException e) { throw new IllegalStateException(m.owner.name + "." + n.name + ": " + e.getMessage()); }
            }
            boolean isVoid = Type.getReturnType(n.desc) == Type.VOID_TYPE;
            StringBuilder tail = new StringBuilder();
            for (var h : handlers.entrySet()) {
                tail.append("E").append(h.getValue()).append(":;\n");
                for (TryCatchBlockNode t : handlerOf.get(h.getKey()))
                    tail.append("  ").append(t.type == null ? "" : "if (is_" + mangle(t.type) + "[ID(exc)]) ").append("{ ").append(v("s0a")).append(" = exc; exc = 0; goto ").append(label(t.handler)).append("; }\n");
                tail.append("  goto X;\n");
            }
            out.append(signature(m)).append(" {\n");
            Set<String> params = new HashSet<>(); int at = m.isStatic() ? 0 : 1; if (at == 1) params.add("l0a");
            for (Type t : Type.getArgumentTypes(n.desc)) { params.add("l" + at + kind(t)); at += t.getSize(); }
            for (String x : vars) if (!params.contains(x)) out.append("  ").append(ctype(x.charAt(x.length() - 1))).append(' ').append(x).append(" = 0;\n");
            if (!m.isStatic()) out.append("  if (!l0a) __builtin_unreachable();\n");
            out.append(o).append(tail).append("X: __attribute__((unused));\n  return").append(isVoid ? "" : " 0").append(";\n}\n");
        }
        String failLabel(int i) {
            StringBuilder key = new StringBuilder(); List<TryCatchBlockNode> list = new ArrayList<>();
            for (TryCatchBlockNode t : n.tryCatchBlocks) if (n.instructions.indexOf(t.start) <= i && i < n.instructions.indexOf(t.end)) { list.add(t); key.append(n.tryCatchBlocks.indexOf(t)).append(','); }
            if (list.isEmpty()) return "X";
            handlerOf.put(key.toString(), list);
            return "E" + handlers.computeIfAbsent(key.toString(), k -> handlers.size());
        }
        void binary(char k, String op) { set(sp - 2, k, s(sp - 2, k) + " " + op + " " + s(sp - 1, k)); }
        void jump(JumpInsnNode j, String cond) { w("if (" + cond + ") goto " + label(j.label) + ";"); }
        void load(char k, String ct) {
            String a = s(sp - 2, 'a'), i = s(sp - 1, 'i'); bounds(a, i);
            set(sp - 2, k, "ELEM(" + ct + ", " + a + ", " + i + ")");
        }
        void store(char k, String ct) { String a = s(sp - 3, 'a'), i = s(sp - 2, 'i'); bounds(a, i); w("ELEM(" + ct + ", " + a + ", " + i + ") = " + s(sp - 1, k) + ";"); }
        void bounds(String a, String i) { nonNull(a); w("if (UNLIKELY((u32)" + i + " >= (u32)LEN(" + a + "))) { THROW_BOUNDS(" + i + ", LEN(" + a + ")); " + fail() + " }"); }
        void shuffle(int from, int... src) {                             // stack[from..] = old values of src
            char[] k = new char[src.length]; StringBuilder b = new StringBuilder("{ ");
            for (int i = 0; i < src.length; i++) { k[i] = type(src[i]); b.append(ctype(k[i])).append(" t").append(i).append(" = ").append(s(src[i])).append("; "); }
            for (int i = 0; i < src.length; i++) b.append(s(from + i, k[i])).append(" = t").append(i).append("; ");
            w(b + "}");
        }

        void one(AbstractInsnNode in) {
            int op = in.getOpcode(), a = sp - 2, b = sp - 1;
            switch (op) {
                case NOP, POP -> {}
                case POP2 -> {}
                case ACONST_NULL -> set(sp, 'a', "0");
                case ICONST_M1, ICONST_0, ICONST_1, ICONST_2, ICONST_3, ICONST_4, ICONST_5 -> set(sp, 'i', "" + (op - ICONST_0));
                case LCONST_0, LCONST_1 -> set(sp, 'l', "" + (op - LCONST_0));
                case BIPUSH, SIPUSH -> set(sp, 'i', "" + ((IntInsnNode) in).operand);
                case LDC -> { Object c = ((LdcInsnNode) in).cst;
                    if (c instanceof String x) set(sp, 'a', "(R)&lit" + literal(x)); else if (c instanceof Integer x) set(sp, 'i', number(x, 'i')); else set(sp, 'l', number((Long) c, 'l')); }
                case ILOAD, LLOAD, ALOAD -> { char k = op == ILOAD ? 'i' : op == LLOAD ? 'l' : 'a'; set(sp, k, l(((VarInsnNode) in).var, k)); }
                case ISTORE, LSTORE, ASTORE -> { char k = op == ISTORE ? 'i' : op == LSTORE ? 'l' : 'a'; w(l(((VarInsnNode) in).var, k) + " = " + s(b, k) + ";"); }
                case IALOAD -> load('i', "int"); case LALOAD -> load('l', "s64"); case AALOAD -> load('a', "R");
                case BALOAD -> load('i', "s8"); case CALOAD -> load('i', "u16"); case SALOAD -> load('i', "s16");
                case IASTORE -> store('i', "int"); case LASTORE -> store('l', "s64"); case AASTORE -> store('a', "R");
                case BASTORE -> store('i', "s8"); case CASTORE -> store('i', "u16"); case SASTORE -> store('i', "s16");
                case DUP -> shuffle(sp, b);
                case DUP_X1 -> shuffle(a, b, a, b);
                case DUP_X2 -> { if (type(a) == 'l') shuffle(a, b, a, b); else shuffle(sp - 3, b, sp - 3, a, b); }
                case DUP2 -> { if (type(b) == 'l') shuffle(sp, b); else shuffle(sp, a, b); }
                case DUP2_X1 -> { if (type(b) == 'l') shuffle(a, b, a, b); else shuffle(sp - 3, a, b, sp - 3, a, b); }
                case DUP2_X2 -> { if (type(b) == 'l') { if (type(a) == 'l') shuffle(a, b, a, b); else shuffle(sp - 3, b, sp - 3, a, b); }
                                  else if (type(sp - 3) == 'l') shuffle(sp - 3, a, b, sp - 3, a, b); else shuffle(sp - 4, a, b, sp - 4, sp - 3, a, b); }
                case SWAP -> shuffle(a, b, a);
                case IADD -> binary('i', "+"); case LADD -> binary('l', "+"); case ISUB -> binary('i', "-"); case LSUB -> binary('l', "-");
                case IMUL -> binary('i', "*"); case LMUL -> binary('l', "*"); case IAND -> binary('i', "&"); case LAND -> binary('l', "&");
                case IOR -> binary('i', "|"); case LOR -> binary('l', "|"); case IXOR -> binary('i', "^"); case LXOR -> binary('l', "^");
                case IDIV, IREM, LDIV, LREM -> { char k = op == IDIV || op == IREM ? 'i' : 'l'; String x = s(a, k), y = s(b, k); boolean div = op == IDIV || op == LDIV;
                    w("if (UNLIKELY(!" + y + ")) { THROW_DIVIDE(); " + fail() + " }");
                    set(a, k, y + " == -1 ? " + (div ? "-" + x : "0") + " : " + x + (div ? " / " : " % ") + y); }
                case INEG -> set(b, 'i', "-" + s(b, 'i')); case LNEG -> set(b, 'l', "-" + s(b, 'l'));
                case ISHL -> set(a, 'i', "(int)((u32)" + s(a, 'i') + " << (" + s(b, 'i') + " & 31))"); case ISHR -> set(a, 'i', s(a, 'i') + " >> (" + s(b, 'i') + " & 31)");
                case IUSHR -> set(a, 'i', "(int)((u32)" + s(a, 'i') + " >> (" + s(b, 'i') + " & 31))");
                case LSHL -> set(a, 'l', "(s64)((u64)" + s(a, 'l') + " << (" + s(b, 'i') + " & 63))"); case LSHR -> set(a, 'l', s(a, 'l') + " >> (" + s(b, 'i') + " & 63)");
                case LUSHR -> set(a, 'l', "(s64)((u64)" + s(a, 'l') + " >> (" + s(b, 'i') + " & 63))");
                case IINC -> { IincInsnNode i = (IincInsnNode) in; w(l(i.var, 'i') + " += " + i.incr + ";"); }
                case I2L -> set(b, 'l', s(b, 'i')); case L2I -> set(b, 'i', "(int)" + s(b, 'l'));
                case I2B -> set(b, 'i', "(s8)" + s(b, 'i')); case I2C -> set(b, 'i', "(u16)" + s(b, 'i')); case I2S -> set(b, 'i', "(s16)" + s(b, 'i'));
                case LCMP -> set(a, 'i', "(" + s(a, 'l') + " > " + s(b, 'l') + ") - (" + s(a, 'l') + " < " + s(b, 'l') + ")");
                case IFEQ, IFNE, IFLT, IFGE, IFGT, IFLE -> jump((JumpInsnNode) in, s(b, 'i') + REL[op - IFEQ] + "0");
                case IF_ICMPEQ, IF_ICMPNE, IF_ICMPLT, IF_ICMPGE, IF_ICMPGT, IF_ICMPLE -> jump((JumpInsnNode) in, s(a, 'i') + REL[op - IF_ICMPEQ] + s(b, 'i'));
                case IF_ACMPEQ -> jump((JumpInsnNode) in, s(a, 'a') + " == " + s(b, 'a')); case IF_ACMPNE -> jump((JumpInsnNode) in, s(a, 'a') + " != " + s(b, 'a'));
                case IFNULL -> jump((JumpInsnNode) in, "!" + s(b, 'a')); case IFNONNULL -> jump((JumpInsnNode) in, s(b, 'a'));
                case GOTO -> w("goto " + label(((JumpInsnNode) in).label) + ";");
                case TABLESWITCH -> { TableSwitchInsnNode t = (TableSwitchInsnNode) in; StringBuilder q = new StringBuilder("switch (" + s(b, 'i') + ") { ");
                    for (int i = 0; i < t.labels.size(); i++) q.append("case ").append(number(t.min + i, 'i')).append(": goto ").append(label(t.labels.get(i))).append("; "); w(q + "default: goto " + label(t.dflt) + "; }"); }
                case LOOKUPSWITCH -> { LookupSwitchInsnNode t = (LookupSwitchInsnNode) in; StringBuilder q = new StringBuilder("switch (" + s(b, 'i') + ") { ");
                    for (int i = 0; i < t.labels.size(); i++) q.append("case ").append(number(t.keys.get(i), 'i')).append(": goto ").append(label(t.labels.get(i))).append("; "); w(q + "default: goto " + label(t.dflt) + "; }"); }
                case IRETURN -> w("return " + s(b, 'i') + ";"); case LRETURN -> w("return " + s(b, 'l') + ";"); case ARETURN -> w("return " + s(b, 'a') + ";"); case RETURN -> w("return;");
                case GETSTATIC, PUTSTATIC -> { FieldInsnNode x = (FieldInsnNode) in; String c = fieldOwner(x.owner, x.name).name; char k = kind(Type.getType(x.desc)); init(c);
                    if (op == GETSTATIC) set(sp, k, staticName(c + "." + x.name)); else w(staticName(c + "." + x.name) + " = " + s(b, k) + ";"); }
                case GETFIELD, PUTFIELD -> { FieldInsnNode x = (FieldInsnNode) in; char k = kind(Type.getType(x.desc)); ClassNode c = fieldOwner(x.owner, x.name);
                    boolean vol = c.fields.stream().anyMatch(q -> q.name.equals(x.name) && (q.access & ACC_VOLATILE) != 0); String p = s(op == GETFIELD ? b : a, 'a'); nonNull(p);
                    String place = "FIELD(" + (vol ? "volatile " : "") + ctype(k) + ", " + p + ", " + offset(x.owner, x.name) + ")";
                    if (op == GETFIELD) set(b, k, place); else w(place + " = " + s(b, k) + ";"); }
                case NEW -> { String t = ((TypeInsnNode) in).desc; init(t); set(sp, 'a', "NEW_OBJECT((int)K_" + mangle(t) + ")"); check(); }
                case NEWARRAY -> { set(b, 'a', "NEW_ARRAY((int)K_" + mangle("[" + PRIM[((IntInsnNode) in).operand - 4]) + ", " + s(b, 'i') + ")"); check(); }
                case ANEWARRAY -> { set(b, 'a', "NEW_ARRAY((int)K_" + mangle(arrayOf(((TypeInsnNode) in).desc)) + ", " + s(b, 'i') + ")"); check(); }
                case MULTIANEWARRAY -> { MultiANewArrayInsnNode x = (MultiANewArrayInsnNode) in; if (x.dims != 2) throw new IllegalStateException("only 2-dimensional array creation is supported");
                    set(a, 'a', "NEW_ARRAY2((int)K_" + mangle(x.desc) + ", (int)K_" + mangle(x.desc.substring(1)) + ", " + s(a, 'i') + ", " + s(b, 'i') + ")"); check(); }
                case ARRAYLENGTH -> { nonNull(s(b, 'a')); set(b, 'i', "LEN(" + s(b, 'a') + ")"); }
                case ATHROW -> { nonNull(s(b, 'a')); w("exc = " + s(b, 'a') + "; " + fail()); }
                case CHECKCAST -> { String p = s(b, 'a'); w("if (UNLIKELY(" + p + " && !is_" + mangle(((TypeInsnNode) in).desc) + "[ID(" + p + ")])) { THROW_CAST(); " + fail() + " }"); }
                case INSTANCEOF -> { String p = s(b, 'a'); set(b, 'i', p + " && is_" + mangle(((TypeInsnNode) in).desc) + "[ID(" + p + ")]"); }
                case INVOKESTATIC, INVOKESPECIAL, INVOKEVIRTUAL, INVOKEINTERFACE -> call((MethodInsnNode) in);
                default -> throw new IllegalStateException("unsupported bytecode " + op);
            }
        }
        static final String[] REL = { " == ", " != ", " < ", " >= ", " > ", " <= " };

        void call(MethodInsnNode c) {
            Type[] args = Type.getArgumentTypes(c.desc); char ret = kind(Type.getReturnType(c.desc)); boolean st = c.getOpcode() == INVOKESTATIC;
            int first = sp - args.length - (st ? 0 : 1); StringBuilder list = new StringBuilder(), types = new StringBuilder("R");
            if (!st) { list.append(s(first, 'a')); nonNull(s(first, 'a')); }
            for (int i = 0; i < args.length; i++) { char k = kind(args[i]); if (!list.isEmpty()) list.append(", "); list.append(s(first + i + (st ? 0 : 1), k)); types.append(", ").append(ctype(k)); }
            String target;
            if (c.owner.startsWith("[")) target = method(VM, "cloneArray", "(Ljava/lang/Object;)Ljava/lang/Object;").c;
            else if (st || c.getOpcode() == INVOKESPECIAL) {
                Method t = method(c.owner, c.name, c.desc);
                if (st) init(c.owner);
                if ((t.node.access & ACC_NATIVE) != 0) {                 // provided by boot/runtime.h; cannot throw
                    String x = "N_" + c.name + "(" + list + ")"; if (ret == 'v') w(x + ";"); else set(first, ret, x); return;
                }
                target = t.c;
            } else {
                Set<String> impls = new LinkedHashSet<>();
                for (String k : live) { String q = k.startsWith("[") ? OBJECT : k; if (isSubtype(q, c.owner)) impls.add(method(q, c.name, c.desc).c); }
                if (impls.isEmpty()) { w("THROW_NULL(); " + fail()); return; }
                if (impls.size() == 1) target = impls.iterator().next();      // only one possible method: call it directly
                else target = "((" + ctype(ret) + " (*)(" + types + "))KLASS(" + s(first, 'a') + ")[" + (7 + slots.computeIfAbsent(c.name + c.desc, k -> slots.size())) + "])";
            }
            String x = target + "(" + list + ")";
            if (ret == 'v') w(x + ";"); else set(first, ret, x);
            check();
        }
    }
}
