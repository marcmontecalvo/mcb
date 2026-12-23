package com.vulpine.mcb.core.arena.design;

/**
 * The draws of Python's {@code random.Random(seed)} for a whole-number seed (Mersenne Twister, MT19937). The custom arena's
 * cover was first drawn with it, so the same form still makes the same arena.
 */
final class PythonRandom {
    private static final int N = 624;
    private static final int M = 397;

    private final int[] state = new int[N];
    private int next = N;

    PythonRandom(long seed) {
        long size = Math.abs(seed);
        int low = (int) size, high = (int) (size >>> 32);
        seed(high == 0 ? new int[] {low} : new int[] {low, high});
    }

    private void seed(int[] key) {
        state[0] = 19650218;
        for (int i = 1; i < N; i++) state[i] = 1812433253 * mixed(i) + i;
        int i = 1, j = 0;
        for (int k = N; k > 0; k--) {
            state[i] = (state[i] ^ mixed(i) * 1664525) + key[j] + j;
            i = step(i);
            j = (j + 1) % key.length;
        }
        for (int k = N - 1; k > 0; k--) {
            state[i] = (state[i] ^ mixed(i) * 1566083941) - i;
            i = step(i);
        }
        state[0] = 0x80000000;
    }

    private int mixed(int i) {
        return state[i - 1] ^ state[i - 1] >>> 30;
    }

    private int step(int i) {
        if (i + 1 < N) return i + 1;
        state[0] = state[N - 1];
        return 1;
    }

    private int word() {
        if (next == N) {
            for (int k = 0; k < N; k++) {
                int y = state[k] & 0x80000000 | state[(k + 1) % N] & 0x7fffffff;
                state[k] = state[(k + M) % N] ^ y >>> 1 ^ ((y & 1) == 0 ? 0 : 0x9908b0df);
            }
            next = 0;
        }
        int y = state[next++];
        y ^= y >>> 11;
        y ^= y << 7 & 0x9d2c5680;
        y ^= y << 15 & 0xefc60000;
        return y ^ y >>> 18;
    }

    /** {@code random()}: 0 up to, not including, 1. */
    double real() {
        long a = word() >>> 5, b = word() >>> 6;
        return (a * 67108864.0 + b) / 9007199254740992.0;
    }

    /** {@code randrange(n)}: 0 to n - 1. */
    int below(int n) {
        int bits = 32 - Integer.numberOfLeadingZeros(n);
        int draw;
        do draw = word() >>> 32 - bits; while (draw >= n);
        return draw;
    }

    /** {@code randint(low, high)}, both ends included. */
    int between(int low, int high) {
        return low + below(high - low + 1);
    }
}
