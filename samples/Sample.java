package com.acme.sample;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Tiny sample file to exercise the viewer's Java support.
 * Shows a package, imports, a class with fields, constructors,
 * methods, a nested enum, a record, and a static nested class.
 */
public final class Sample {

    public static final String GREETING = "hello";
    private static final int MAX_ITEMS = 100;

    private final List<String> items = new ArrayList<>();
    private int count;

    public Sample() {
        this(0);
    }

    public Sample(int initial) {
        this.count = initial;
    }

    public int add(String item) {
        Objects.requireNonNull(item, "item");
        if (items.size() >= MAX_ITEMS) {
            throw new IllegalStateException("full");
        }
        items.add(item);
        count++;
        return count;
    }

    public List<String> items() {
        return List.copyOf(items);
    }

    @Override
    public String toString() {
        return "Sample{count=" + count + ", items=" + items + "}";
    }

    public enum Severity {
        INFO,
        WARNING,
        ERROR,
        CRITICAL;

        public boolean isFatal() {
            return this == ERROR || this == CRITICAL;
        }
    }

    public record Point(int x, int y) {
        public Point {
            if (x < 0 || y < 0) {
                throw new IllegalArgumentException("negative coords");
            }
        }

        public Point translate(int dx, int dy) {
            return new Point(x + dx, y + dy);
        }
    }

    public static final class Builder {
        private int initial = 0;

        public Builder withInitial(int value) {
            this.initial = value;
            return this;
        }

        public Sample build() {
            return new Sample(initial);
        }
    }
}
