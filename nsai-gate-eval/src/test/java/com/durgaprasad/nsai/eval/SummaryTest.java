package com.durgaprasad.nsai.eval;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SummaryTest {

    @Test
    void wilsonIntervals() {
        assertThat(Summary.wilson(247, 251)).isEqualTo("96.0-99.4%");
        assertThat(Summary.wilson(255, 255)).isEqualTo("98.5-100.0%");
        assertThat(Summary.wilson(0, 349)).isEqualTo("0.0-1.1%");
        assertThat(Summary.wilson(0, 0)).isEqualTo("n/a");
    }
}
