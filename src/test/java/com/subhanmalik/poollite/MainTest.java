package com.subhanmalik.poollite;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class MainTest {

    @Test
    void helpExitsCleanly() throws Exception {
        Main.main(new String[]{"--help"});
    }

    @Test
    void benchRunsAgainstFakeFactory() throws Exception {
        Main.main(new String[]{
                "bench", "--size", "2", "--threads", "4", "--ops", "20", "--latency-ms", "1"});
    }

    @Test
    void demoWithoutUrlIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Main.main(new String[]{"demo"}));
    }

    @Test
    void unknownCommandIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> Main.main(new String[]{"frobnicate"}));
    }
}
