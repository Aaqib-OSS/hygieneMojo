package io.github.hygienelabs.hygiene.validator;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static io.github.hygienelabs.hygiene.validator.ClassConstants.u1;
import static io.github.hygienelabs.hygiene.validator.ClassConstants.u2;

// the instructions of a method. a jump says how many bytes it goes, which depends on the numbers of the constants.
// here it says to which instruction
final class ClassInstructions {

    private static final int LDC = 18;
    private static final int LDC_W = 19;
    private static final int WIDE = 196;
    private static final int IINC = 132;

    private final ClassConstants constants;
    private final ByteBuffer code;
    private final int start;
    // the number of the instruction that starts at a byte, -1 inside of an instruction
    private final int[] numbers;

    ClassInstructions(ClassConstants constants, ByteBuffer code) {
        this.constants = constants;
        this.code = code;
        start = code.position();
        numbers = new int[code.remaining() + 1];
        Arrays.fill(numbers, -1);
        int number = 0;
        while (code.hasRemaining()) {
            numbers[code.position() - start] = number++;
            instruction(null);
        }
        // the end of a range can be behind the last one
        numbers[numbers.length - 1] = number;
        code.position(start);
    }

    int number(int position) {
        if (position < 0 || position >= numbers.length || numbers[position] < 0) {
            throw new IllegalArgumentException("no instruction at " + position);
        }
        return numbers[position];
    }

    String text() {
        StringBuilder text = new StringBuilder();
        while (code.hasRemaining()) {
            instruction(text);
            text.append('\n');
        }
        return text.toString();
    }

    // only moves on when there is no text to write to, because the numbers aren't known yet
    private void instruction(StringBuilder text) {
        int at = code.position() - start;
        int instruction = u1(code);
        // both load a constant, it depends on the number of the constant which one is used
        if (text != null) text.append(instruction == LDC_W ? LDC : instruction);
        switch (instruction) {
            case 16, 21, 22, 23, 24, 25, 54, 55, 56, 57, 58, 169, 188 -> plain(text, u1(code));
            case 17 -> plain(text, u2(code));
            case LDC -> constant(text, u1(code));
            case LDC_W, 20, 178, 179, 180, 181, 182, 183, 184, 187, 189, 192, 193 -> constant(text, u2(code));
            case IINC -> {
                plain(text, u1(code));
                plain(text, u1(code));
            }
            case 153, 154, 155, 156, 157, 158, 159, 160, 161, 162, 163, 164, 165, 166, 167, 168, 198, 199 ->
                    jump(text, at + code.getShort());
            case 200, 201 -> jump(text, at + code.getInt());
            case 170 -> tableSwitch(text, at);
            case 171 -> lookupSwitch(text, at);
            // interface method and call, both with two bytes that say nothing new
            case 185, 186 -> {
                constant(text, u2(code));
                plain(text, u2(code));
            }
            case 197 -> {
                constant(text, u2(code));
                plain(text, u1(code));
            }
            case WIDE -> {
                int wide = u1(code);
                plain(text, wide);
                plain(text, u2(code));
                if (wide == IINC) plain(text, u2(code));
            }
            default -> {
                if (instruction > 201) throw new IllegalArgumentException("unknown instruction " + instruction);
            }
        }
    }

    private void tableSwitch(StringBuilder text, int at) {
        skipPadding();
        jump(text, at + code.getInt());
        int low = code.getInt();
        int high = code.getInt();
        plain(text, low);
        for (long value = low; value <= high; value++) {
            jump(text, at + code.getInt());
        }
    }

    private void lookupSwitch(StringBuilder text, int at) {
        skipPadding();
        jump(text, at + code.getInt());
        for (int count = code.getInt(); count > 0; count--) {
            plain(text, code.getInt());
            jump(text, at + code.getInt());
        }
    }

    private void skipPadding() {
        while ((code.position() - start) % 4 != 0) {
            code.get();
        }
    }

    private void plain(StringBuilder text, int value) {
        if (text != null) text.append(' ').append(value);
    }

    private void constant(StringBuilder text, int index) {
        if (text != null) text.append(' ').append(constants.text(index));
    }

    private void jump(StringBuilder text, int position) {
        if (text != null) text.append(" @").append(number(position));
    }
}
