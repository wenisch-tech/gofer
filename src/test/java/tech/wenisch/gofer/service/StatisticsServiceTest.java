package tech.wenisch.gofer.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StatisticsServiceTest {

    @Test
    void percentilesUseTheNearestRank() {
        List<Long> sorted = List.of(10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L);
        assertThat(StatisticsService.percentile(sorted, 0.5)).isEqualTo(50);
        assertThat(StatisticsService.percentile(sorted, 0.9)).isEqualTo(90);
        assertThat(StatisticsService.percentile(sorted, 1.0)).isEqualTo(100);
        assertThat(StatisticsService.percentile(List.of(7L), 0.9)).isEqualTo(7);
    }

    @Test
    void parsesRangesLeniently() {
        assertThat(StatisticsService.Range.parse("day")).isEqualTo(StatisticsService.Range.DAY);
        assertThat(StatisticsService.Range.parse("ALL")).isEqualTo(StatisticsService.Range.ALL);
        assertThat(StatisticsService.Range.parse("nonsense")).isEqualTo(StatisticsService.Range.WEEK);
        assertThat(StatisticsService.Range.parse(null)).isEqualTo(StatisticsService.Range.WEEK);
    }
}
