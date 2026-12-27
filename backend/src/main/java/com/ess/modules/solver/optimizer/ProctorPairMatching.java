package com.ess.modules.solver.optimizer;

import java.util.Arrays;
import java.util.BitSet;
import java.util.function.BiPredicate;

/**
 * Exact same-slot staffing fallback. The graph combines HC-06 (faculty, including
 * legacy unknown faculty) and HC-07 (different departments), so it is not necessarily
 * bipartite. Edmonds' alternating-path contraction avoids enumerating team permutations.
 */
final class ProctorPairMatching {
    private final BitSet[] edges;
    private final int[] mate;
    private final int[] parent;
    private final int[] base;
    private final int[] queue;
    private final boolean[] inTree;
    private final boolean[] contracted;
    private final boolean[] ancestors;
    private final Runnable checkDeadline;

    private ProctorPairMatching(int size, BiPredicate<Integer, Integer> compatible, Runnable checkDeadline) {
        this.checkDeadline = checkDeadline;
        edges = new BitSet[size];
        mate = new int[size];
        parent = new int[size];
        base = new int[size];
        queue = new int[size];
        inTree = new boolean[size];
        contracted = new boolean[size];
        ancestors = new boolean[size];
        Arrays.fill(mate, -1);
        for (int i = 0; i < size; i++) edges[i] = new BitSet(size);
        for (int i = 0; i < size; i++) {
            checkDeadline.run();
            for (int j = i + 1; j < size; j++) {
                if ((j & 63) == 0) checkDeadline.run();
                if (compatible.test(i, j)) {
                    edges[i].set(j);
                    edges[j].set(i);
                }
            }
        }
    }

    /** Returns roomCount pairs, encoded as partner indices; unassigned proctors have -1. */
    static int[] complete(int size, int roomCount, BiPredicate<Integer, Integer> compatible, Runnable checkDeadline) {
        if (roomCount <= 0 || size / 2 < roomCount) return new int[0];
        var graph = new ProctorPairMatching(size, compatible, checkDeadline);
        int pairs = 0;
        // Visiting vertices/neighbours in stable duty order favours lower-duty
        // proctors without invalidating an existing room pair to chase a preference.
        for (int root = 0; root < size; root++) {
            checkDeadline.run();
            if (graph.mate[root] == -1 && graph.augment(root) && ++pairs == roomCount) return graph.mate;
        }
        return new int[0];
    }

    private boolean augment(int root) {
        Arrays.fill(parent, -1);
        Arrays.fill(inTree, false);
        for (int i = 0; i < base.length; i++) base[i] = i;
        int head = 0;
        int tail = 0;
        queue[tail++] = root;
        inTree[root] = true;
        while (head < tail) {
            checkDeadline.run();
            int v = queue[head++];
            for (int u = edges[v].nextSetBit(0); u != -1; u = edges[v].nextSetBit(u + 1)) {
                if ((u & 63) == 0) checkDeadline.run();
                if (base[v] == base[u] || mate[v] == u) continue;
                if (u == root || (mate[u] != -1 && parent[mate[u]] != -1)) {
                    // An edge between two outer vertices closes an odd cycle. Contract it
                    // to their common ancestor while retaining parent links for expansion.
                    int ancestor = commonAncestor(v, u);
                    Arrays.fill(contracted, false);
                    markCycle(v, ancestor, u);
                    markCycle(u, ancestor, v);
                    for (int i = 0; i < base.length; i++) {
                        if (!contracted[base[i]]) continue;
                        base[i] = ancestor;
                        if (!inTree[i]) {
                            inTree[i] = true;
                            queue[tail++] = i;
                        }
                    }
                } else if (parent[u] == -1) {
                    parent[u] = v;
                    if (mate[u] == -1) {
                        flipPath(u);
                        return true;
                    }
                    int partner = mate[u];
                    if (!inTree[partner]) {
                        inTree[partner] = true;
                        queue[tail++] = partner;
                    }
                }
            }
        }
        return false;
    }

    private int commonAncestor(int a, int b) {
        Arrays.fill(ancestors, false);
        while (true) {
            a = base[a];
            ancestors[a] = true;
            if (mate[a] == -1) break;
            a = parent[mate[a]];
        }
        while (!ancestors[base[b]]) b = parent[mate[base[b]]];
        return base[b];
    }

    private void markCycle(int v, int ancestor, int child) {
        while (base[v] != ancestor) {
            int partner = mate[v];
            contracted[base[v]] = true;
            contracted[base[partner]] = true;
            parent[v] = child;
            child = partner;
            v = parent[partner];
        }
    }

    private void flipPath(int v) {
        while (v != -1) {
            int previous = parent[v];
            int next = mate[previous];
            mate[v] = previous;
            mate[previous] = v;
            v = next;
        }
    }
}
