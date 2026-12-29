package it;

public class Clean {

    Runnable first() {
        return () -> System.gc();
    }

    int second(int number) {
        final int factor = 5;
        return number * factor;
    }
}
