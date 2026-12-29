package io.github.hygienelabs.hygiene.validator;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static io.github.hygienelabs.hygiene.validator.ClassConstants.u1;
import static io.github.hygienelabs.hygiene.validator.ClassConstants.u2;

/**
 * What a class file says, without the things that don't change what the class does: line numbers, names of local
 * variables, the numbers of constants and of lambdas. Whatever this class doesn't know is an error and never left
 * out, because a comparison would call it the same.
 */
final class ClassContent {

    enum Difference { NONE, ORDER, CODE }

    private static final int MAGIC = 0xCAFEBABE;
    private static final int SYNTHETIC = 0x1000;

    // for debuggers. the bootstrap methods are part of the constants that use them
    private static final Set<String> NOT_CODE = Set.of("SourceFile", "SourceDebugExtension", "LineNumberTable",
            "LocalVariableTable", "LocalVariableTypeTable", "BootstrapMethods");

    private static final IntUnaryOperator NO_CODE = position -> {
        throw new IllegalArgumentException("a position in the code, outside of the code");
    };

    // the name is null when the compiler added it
    private record Member(String name, String text) {}

    private record Method(int flags, String name, String descriptor, int attributes) {}

    private final ByteBuffer file;
    private final ClassConstants constants;
    private final Map<String, Method> lambdas = new HashMap<>();
    private final Set<String> usedLambdas = new LinkedHashSet<>();

    private final String name;
    private String sourceFile;
    private String declaration;
    private final List<Member> members = new ArrayList<>();
    private final List<String> order = new ArrayList<>();

    /** Fails with an {@link IllegalArgumentException} when it doesn't understand something. */
    static ClassContent read(byte[] bytes) {
        try {
            return new ClassContent(ByteBuffer.wrap(bytes));
        } catch (BufferUnderflowException | IndexOutOfBoundsException | NegativeArraySizeException e) {
            throw new IllegalArgumentException("not a complete class file", e);
        }
    }

    private ClassContent(ByteBuffer file) {
        this.file = file;
        if (file.getInt() != MAGIC) throw new IllegalArgumentException("not a class file");
        StringBuilder text = new StringBuilder("version ").append(file.getInt());
        constants = new ClassConstants(file);
        text.append(" flags ").append(u2(file));
        name = constants.className(u2(file));
        text.append(" class ").append(name);
        text.append(" extends ").append(constants.optional(u2(file)));
        text.append(" implements ").append(list(file, () -> constants.text(u2(file))));

        List<Method> fields = readMembers();
        List<Method> methods = readMembers();
        int attributes = file.position();
        forEachAttribute(file, (attribute, in) -> {
            if (attribute.equals("BootstrapMethods")) constants.readBootstrapMethods(in);
            if (attribute.equals("SourceFile")) sourceFile = constants.utf8(u2(in));
        });
        if (file.hasRemaining()) throw new IllegalArgumentException("something behind the end of the class");

        for (Method method : methods) {
            if (method.name().startsWith("lambda$") && (method.flags() & SYNTHETIC) != 0) {
                lambdas.put(name + "." + method.name() + method.descriptor(), method);
            }
        }
        constants.expandLambdas(this::lambda);

        fields.forEach(field -> add("field ", field));
        methods.stream().filter(method -> !lambdas.containsValue(method)).forEach(method -> add("method ", method));
        // one that nothing uses would get lost
        lambdas.forEach((key, method) -> {
            if (!usedLambdas.contains(key)) add("method ", method);
        });
        declaration = text.append(attributes(file.duplicate().position(attributes), NO_CODE)).toString();
    }

    /** The name with dots and {@code $}, like {@link Class#getName()}. */
    String name() {
        return name.replace('/', '.');
    }

    /** The path of the source file below its source root, null when the class doesn't say it. */
    String sourcePath() {
        return sourceFile == null ? null : name.substring(0, name.lastIndexOf('/') + 1) + sourceFile;
    }

    boolean mentions(String className) {
        String type = className.replace('.', '/');
        return Stream.concat(Stream.of(declaration), members.stream().map(Member::text))
                .anyMatch(text -> containsName(text, type));
    }

    Difference differenceTo(ClassContent other) {
        if (!declaration.equals(other.declaration) || !texts().equals(other.texts())) return Difference.CODE;
        return order.equals(other.order) ? Difference.NONE : Difference.ORDER;
    }

    /** Names of the fields and methods in the source that only one of both has, or that aren't the same. */
    Set<String> differentMembers(ClassContent other) {
        Set<String> names = new LinkedHashSet<>();
        onlyIn(this, other, names);
        onlyIn(other, this, names);
        return names;
    }

    private static void onlyIn(ClassContent one, ClassContent other, Collection<String> names) {
        List<String> texts = other.texts();
        one.members.stream().filter(member -> !texts.contains(member.text())).map(Member::name)
                .filter(Objects::nonNull).forEach(names::add);
    }

    private List<String> texts() {
        return members.stream().map(Member::text).sorted().toList();
    }

    private static boolean containsName(String text, String type) {
        for (int at = text.indexOf(type); at >= 0; at = text.indexOf(type, at + 1)) {
            int end = at + type.length();
            boolean starts = at == 0 || text.charAt(at - 1) != '/' && !Character.isJavaIdentifierPart(text.charAt(at - 1))
                    || text.charAt(at - 1) == 'L';
            boolean ends = end == text.length() || !Character.isJavaIdentifierPart(text.charAt(end)) && text.charAt(end) != '/';
            if (starts && ends) return true;
        }
        return false;
    }

    private List<Method> readMembers() {
        List<Method> found = new ArrayList<>();
        for (int count = u2(file); count > 0; count--) {
            found.add(new Method(u2(file), constants.utf8(u2(file)), constants.utf8(u2(file)), file.position()));
            forEachAttribute(file, (attribute, in) -> {});
        }
        return found;
    }

    private void add(String kind, Method member) {
        order.add(member.name() + member.descriptor());
        members.add(new Member(isAdded(member) ? null : member.name(), kind + content(member, member.name())));
    }

    // such as access$100, which nobody finds in the source
    private static boolean isAdded(Method member) {
        return (member.flags() & SYNTHETIC) != 0 && member.name().contains("$");
    }

    private String content(Method member, String shownName) {
        return member.flags() + " " + shownName + " " + member.descriptor()
                + attributes(file.duplicate().position(member.attributes()), NO_CODE);
    }

    private String lambda(String key) {
        Method method = lambdas.get(key);
        if (method == null) return null;
        usedLambdas.add(key);
        return content(method, "lambda");
    }

    private interface Attribute {
        void read(String name, ByteBuffer in);
    }

    private void forEachAttribute(ByteBuffer in, Attribute action) {
        for (int count = u2(in); count > 0; count--) {
            String attribute = constants.utf8(u2(in));
            int length = in.getInt();
            action.read(attribute, in.slice(in.position(), length));
            in.position(in.position() + length);
        }
    }

    // number gives the instruction at a position in the code around the attribute
    private String attributes(ByteBuffer from, IntUnaryOperator number) {
        StringBuilder text = new StringBuilder();
        forEachAttribute(from, (attribute, in) -> {
            if (NOT_CODE.contains(attribute)) return;
            text.append("\n").append(attribute).append(" ").append(attribute(attribute, in, number));
            if (in.hasRemaining()) throw new IllegalArgumentException("the end of " + attribute + " is unknown");
        });
        return text.append("\n").toString();
    }

    private String attribute(String attribute, ByteBuffer in, IntUnaryOperator number) {
        Supplier<String> constant = () -> constants.text(u2(in));
        return switch (attribute) {
            case "Synthetic", "Deprecated" -> "";
            case "ConstantValue", "Signature", "NestHost" -> constant.get();
            case "Exceptions" -> list(in, constant).toString();
            case "EnclosingMethod" -> constant.get() + " " + constants.optional(u2(in));
            // sets, their order comes from the constants
            case "NestMembers" -> sorted(list(in, constant)).toString();
            case "PermittedSubclasses" -> ordered(list(in, constant));
            case "InnerClasses" -> ordered(list(in, () -> constant.get() + " " + constants.optional(u2(in)) + " "
                    + constants.optional(u2(in)) + " " + u2(in)));
            case "MethodParameters" -> list(u1(in), () -> constants.optional(u2(in)) + " " + u2(in)).toString();
            case "Record" -> list(in, () -> constant.get() + " " + constant.get() + attributesHere(in)).toString();
            case "AnnotationDefault" -> elementValue(in);
            case "RuntimeVisibleAnnotations", "RuntimeInvisibleAnnotations" ->
                    list(in, () -> annotation(in)).toString();
            case "RuntimeVisibleParameterAnnotations", "RuntimeInvisibleParameterAnnotations" ->
                    list(u1(in), () -> list(in, () -> annotation(in)).toString()).toString();
            case "RuntimeVisibleTypeAnnotations", "RuntimeInvisibleTypeAnnotations" ->
                    list(in, () -> typeAnnotation(in, number)).toString();
            case "Code" -> code(in);
            case "StackMapTable" -> stackMap(in, number);
            default -> throw new IllegalArgumentException("unknown attribute " + attribute);
        };
    }

    private String attributesHere(ByteBuffer in) {
        String text = attributes(in.duplicate(), NO_CODE);
        forEachAttribute(in, (attribute, content) -> {});
        return text;
    }

    private String ordered(List<String> entries) {
        order.addAll(entries);
        return sorted(entries).toString();
    }

    private static List<String> sorted(List<String> entries) {
        List<String> copy = new ArrayList<>(entries);
        Collections.sort(copy);
        return copy;
    }

    private static List<String> list(ByteBuffer in, Supplier<String> entry) {
        return list(u2(in), entry);
    }

    private static List<String> list(int count, Supplier<String> entry) {
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            entries.add(entry.get());
        }
        return entries;
    }

    private String code(ByteBuffer in) {
        StringBuilder text = new StringBuilder("stack ").append(u2(in)).append(" locals ").append(u2(in)).append('\n');
        int length = in.getInt();
        ClassInstructions code = new ClassInstructions(constants, in.slice(in.position(), length));
        in.position(in.position() + length);
        text.append(code.text());
        text.append(list(in, () -> "try @" + code.number(u2(in)) + " @" + code.number(u2(in))
                + " catch @" + code.number(u2(in)) + " " + constants.optional(u2(in))));
        text.append(attributes(in.duplicate(), code::number));
        forEachAttribute(in, (attribute, content) -> {});
        return text.toString();
    }

    private String stackMap(ByteBuffer in, IntUnaryOperator number) {
        int[] position = {-1};
        IntUnaryOperator next = offset -> number.applyAsInt(position[0] += offset + 1);
        return list(in, () -> {
            int type = u1(in);
            // the type also says how far it is to the next frame, when that is not far
            if (type < 64) return "same @" + next.applyAsInt(type);
            if (type < 128) return "stack @" + next.applyAsInt(type - 64) + " " + verificationType(in, number);
            if (type < 247) throw new IllegalArgumentException("unknown frame " + type);
            int at = next.applyAsInt(u2(in));
            if (type == 247) return "stack @" + at + " " + verificationType(in, number);
            if (type == 251) return "same @" + at;
            if (type < 251) return "chop " + (251 - type) + " @" + at;
            if (type < 255) return "append @" + at + " " + list(type - 251, () -> verificationType(in, number));
            return "full @" + at + " " + list(in, () -> verificationType(in, number))
                    + " " + list(in, () -> verificationType(in, number));
        }).toString();
    }

    private String verificationType(ByteBuffer in, IntUnaryOperator number) {
        int type = u1(in);
        if (type == 7) return constants.text(u2(in));
        if (type == 8) return "new @" + number.applyAsInt(u2(in));
        if (type > 8) throw new IllegalArgumentException("unknown type " + type);
        return String.valueOf(type);
    }

    private String annotation(ByteBuffer in) {
        return "@" + constants.text(u2(in))
                + list(in, () -> constants.text(u2(in)) + "=" + elementValue(in));
    }

    private String elementValue(ByteBuffer in) {
        char kind = (char) u1(in);
        return kind + " " + switch (kind) {
            case 'B', 'C', 'D', 'F', 'I', 'J', 'S', 'Z', 's', 'c' -> constants.text(u2(in));
            case 'e' -> constants.text(u2(in)) + " " + constants.text(u2(in));
            case '@' -> annotation(in);
            case '[' -> list(in, () -> elementValue(in)).toString();
            default -> throw new IllegalArgumentException("unknown annotation value " + kind);
        };
    }

    private String typeAnnotation(ByteBuffer in, IntUnaryOperator number) {
        int target = u1(in);
        String where = switch (target) {
            case 0x00, 0x01, 0x16 -> String.valueOf(u1(in));
            case 0x10, 0x17, 0x42 -> String.valueOf(u2(in));
            case 0x11, 0x12 -> u1(in) + " " + u1(in);
            case 0x13, 0x14, 0x15 -> "";
            case 0x40, 0x41 -> list(in, () -> {
                int start = u2(in);
                return "@" + number.applyAsInt(start) + " @" + number.applyAsInt(start + u2(in)) + " " + u2(in);
            }).toString();
            case 0x43, 0x44, 0x45, 0x46 -> "@" + number.applyAsInt(u2(in));
            case 0x47, 0x48, 0x49, 0x4A, 0x4B -> "@" + number.applyAsInt(u2(in)) + " " + u1(in);
            default -> throw new IllegalArgumentException("unknown place of an annotation " + target);
        };
        return target + " " + where + " " + list(u1(in), () -> u1(in) + " " + u1(in)) + " " + annotation(in);
    }
}
