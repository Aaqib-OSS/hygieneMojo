package io.github.hygienelabs.hygiene.validator;

import io.github.hygienelabs.hygiene.json.Json;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

// the constant pool of a class file. the numbers in it depend on the order of the code,
// so everything that a number stands for is written out
final class ClassConstants {

    // a constant can use others. a file that is made by a compiler never gets near this
    private static final int MAX_DEPTH = 200;

    private final ByteBuffer file;
    // 0 where no constant starts
    private final int[] positions;
    private final List<int[]> bootstrapMethods = new ArrayList<>();
    private UnaryOperator<String> lambdas = method -> null;
    private int depth;

    // leaves the position of the buffer behind the constant pool
    ClassConstants(ByteBuffer file) {
        this.file = file.duplicate();
        positions = new int[u2(file)];
        for (int i = 1; i < positions.length; i++) {
            positions[i] = file.position();
            int tag = u1(file);
            int size = switch (tag) {
                case 1 -> u2(file);
                case 7, 8, 16, 19, 20 -> 2;
                case 15 -> 3;
                case 3, 4, 9, 10, 11, 12, 17, 18 -> 4;
                case 5, 6 -> 8;
                default -> throw new IllegalArgumentException("unknown constant " + tag);
            };
            file.position(file.position() + size);
            // the format gives long and double two numbers
            if (tag == 5 || tag == 6) i++;
        }
    }

    static int u1(ByteBuffer in) {
        return in.get() & 0xff;
    }

    static int u2(ByteBuffer in) {
        return in.getShort() & 0xffff;
    }

    void readBootstrapMethods(ByteBuffer in) {
        for (int count = u2(in); count > 0; count--) {
            int handle = u2(in);
            int[] method = new int[u2(in) + 1];
            method[0] = handle;
            for (int i = 1; i < method.length; i++) {
                method[i] = u2(in);
            }
            bootstrapMethods.add(method);
        }
    }

    // gives the content of a lambda for its name and descriptor, null for other methods.
    // a lambda is a method with a number in its name, which changes when the code around it moves
    void expandLambdas(UnaryOperator<String> lambdas) {
        this.lambdas = lambdas;
    }

    String utf8(int index) {
        int at = position(index);
        if (file.get(at) != 1) throw new IllegalArgumentException("constant " + index + " is not a text");
        int length = second(at);
        byte[] text = new byte[length + 2];
        file.get(at + 1, text);
        // the same format as in a class file
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(text))) {
            return in.readUTF();
        } catch (IOException e) {
            throw new IllegalArgumentException("constant " + index + " is not a text", e);
        }
    }

    // the name that a class constant has
    String className(int index) {
        int at = position(index);
        if (file.get(at) != 7) throw new IllegalArgumentException("constant " + index + " is not a class");
        return utf8(second(at));
    }

    String optional(int index) {
        return index == 0 ? "-" : text(index);
    }

    String text(int index) {
        if (++depth > MAX_DEPTH) throw new IllegalArgumentException("constant " + index + " uses itself");
        try {
            int at = position(index);
            int tag = file.get(at);
            return switch (tag) {
                // always quoted, so that two different constants never look the same
                case 1 -> Json.quote(utf8(index));
                case 3 -> "int " + file.getInt(at + 1);
                case 4 -> "float " + Integer.toHexString(file.getInt(at + 1));
                case 5 -> "long " + file.getLong(at + 1);
                case 6 -> "double " + Long.toHexString(file.getLong(at + 1));
                case 7 -> "class " + text(second(at));
                case 8 -> "string " + text(second(at));
                case 9 -> "field " + text(second(at)) + " " + text(third(at));
                case 10 -> "method " + text(second(at)) + " " + text(third(at));
                case 11 -> "interface method " + text(second(at)) + " " + text(third(at));
                case 12 -> text(second(at)) + " " + text(third(at));
                case 15 -> handle(at);
                case 16 -> "method type " + text(second(at));
                case 17 -> "constant " + dynamic(at);
                case 18 -> "call " + dynamic(at);
                case 19 -> "module " + text(second(at));
                default -> "package " + text(second(at));
            };
        } finally {
            depth--;
        }
    }

    private String handle(int at) {
        int index = number(at + 2);
        int method = position(index);
        int nameAndType = position(third(method));
        if (file.get(nameAndType) != 12) throw new IllegalArgumentException("a method without a name");
        String lambda = lambdas.apply(className(second(method)) + "."
                + utf8(second(nameAndType)) + utf8(third(nameAndType)));
        return "handle " + file.get(at + 1) + " "
                + (lambda == null ? text(index) : file.get(method) + " {" + lambda + "}");
    }

    private String dynamic(int at) {
        int index = second(at);
        if (index >= bootstrapMethods.size()) throw new IllegalArgumentException("no bootstrap method " + index);
        StringBuilder text = new StringBuilder("(");
        for (int part : bootstrapMethods.get(index)) {
            text.append(text(part)).append(", ");
        }
        return text.append(") ").append(text(third(at))).toString();
    }

    private int second(int at) {
        return number(at + 1);
    }

    private int third(int at) {
        return number(at + 3);
    }

    private int number(int at) {
        return file.getShort(at) & 0xffff;
    }

    private int position(int index) {
        if (index >= positions.length || positions[index] == 0) {
            throw new IllegalArgumentException("no constant " + index);
        }
        return positions[index];
    }
}
