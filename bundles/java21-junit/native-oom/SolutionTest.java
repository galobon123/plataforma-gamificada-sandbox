package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

final class SolutionTest {

    @Test
    @DisplayName("Debe provocar OOM killer a nivel cgroup (SIGKILL 137)")
    void shouldTriggerCgroupOom() {
        final Solution solution = new Solution();
        solution.execute();
    }
}
