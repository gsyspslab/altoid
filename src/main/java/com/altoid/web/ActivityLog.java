package com.altoid.web;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/** In-memory ring buffer of recent operator-facing events for the web activity console. */
public final class ActivityLog {
    private static final ActivityLog INSTANCE = new ActivityLog();
    private static final int MAX_LINES = 500;

    private final Deque<Line> lines = new ConcurrentLinkedDeque<>();
    private final AtomicLong nextId = new AtomicLong(1);

    public static ActivityLog get() {
        return INSTANCE;
    }

    public synchronized long append(String level, String message) {
        if (message == null || message.isBlank()) {
            return nextId.get();
        }
        Line line = new Line();
        line.id = nextId.getAndIncrement();
        line.at = Instant.now().toString();
        line.level = level != null ? level : "info";
        line.message = message.trim();
        lines.addLast(line);
        while (lines.size() > MAX_LINES) {
            lines.pollFirst();
        }
        return line.id;
    }

    public synchronized Snapshot snapshotAfter(long afterId) {
        List<Line> out = new ArrayList<>();
        long last = afterId;
        for (Line line : lines) {
            if (line.id > afterId) {
                out.add(line);
                last = line.id;
            }
        }
        Snapshot snap = new Snapshot();
        snap.lines = out;
        snap.lastId = last;
        return snap;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static final class Snapshot {
        public List<Line> lines = List.of();
        public long lastId;
    }

    public static final class Line {
        public long id;
        public String at;
        public String level;
        public String message;
    }
}