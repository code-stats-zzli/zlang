package z.runtime.vm;

import java.util.ArrayDeque;
import java.util.Deque;

/** 显式调用栈：既便于调试，也为 GC 提供根集入口。 */
public final class ZStack {
    private final Deque<Frame> frames = new ArrayDeque<>();

    public void push(Frame frame) { frames.push(frame); }
    public Frame pop() { return frames.pop(); }
    public Iterable<Frame> frames() { return frames; }
    public int depth() { return frames.size(); }
}
