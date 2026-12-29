package com.aomarai.delta.core;

import java.util.Iterator;
import java.util.NoSuchElementException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * An intrusive doubly-linked list (M10, #224): nodes carry their own
 * links, so a node can be unlinked in O(1) without a search. Used by
 * chunked-region iteration and rasterizer work queues.
 */
@NullMarked
public final class DoublyLinkedList<T> implements Iterable<T> {

    /** A list node; links are managed by the owning list. */
    public static final class Node<T> {
        private @Nullable Node<T> next;
        private @Nullable Node<T> prev;
        private final T value;

        public Node(T value) {
            this.value = value;
        }

        public T value() {
            return value;
        }

        public @Nullable Node<T> next() {
            return next;
        }

        public @Nullable Node<T> prev() {
            return prev;
        }
    }

    private @Nullable Node<T> head;
    private @Nullable Node<T> tail;
    private int size = 0;

    /** Append a value; returns its node. */
    public Node<T> add(T value) {
        Node<T> node = new Node<>(value);
        if (tail == null) {
            head = node;
        } else {
            tail.next = node;
            node.prev = tail;
        }
        tail = node;
        size++;
        return node;
    }

    /** Remove a node previously returned by {@link #add}; false when not present. */
    public boolean remove(Node<T> node) {
        if (node.prev == null && node.next == null && node != head && node != tail) {
            return false; // detached node
        }
        if (node.prev != null) {
            node.prev.next = node.next;
        } else {
            head = node.next;
        }
        if (node.next != null) {
            node.next.prev = node.prev;
        } else {
            tail = node.prev;
        }
        node.next = null;
        node.prev = null;
        size--;
        return true;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public @Nullable Node<T> head() {
        return head;
    }

    public @Nullable Node<T> tail() {
        return tail;
    }

    @Override
    public Iterator<T> iterator() {
        return new Iterator<>() {
            private @Nullable Node<T> current = head;

            @Override
            public boolean hasNext() {
                return current != null;
            }

            @Override
            public T next() {
                if (current == null) {
                    throw new NoSuchElementException();
                }
                T value = current.value;
                current = current.next;
                return value;
            }
        };
    }
}
