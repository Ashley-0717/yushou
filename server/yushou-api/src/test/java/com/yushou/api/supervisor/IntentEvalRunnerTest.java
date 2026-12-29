package com.yushou.api.supervisor;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A1 验收口径：评测集 ≥60 条覆盖 6 场景，路由准确率 ≥85%。 */
class IntentEvalRunnerTest {

    private final IntentEvalRunner runner = new IntentEvalRunner(new ObjectMapper());

    @Test
    void evalSetCoversSixScenesWithAtLeastSixtyCases() {
        List<IntentEvalRunner.EvalCase> cases = runner.loadCases();
        assertThat(cases.size()).isGreaterThanOrEqualTo(60);
        for (String scene : SupervisorScenes.ORDER) {
            long count = cases.stream().filter(c -> scene.equals(c.expectedScene())).count();
            assertThat(count).as(scene + " 的样例数").isGreaterThanOrEqualTo(10);
        }
    }

    @Test
    void offlineRoutingAccuracyReachesTarget() {
        IntentEvalRunner.EvalReport report = runner.evaluateOffline();
        assertThat(report.accuracy())
                .as("错分明细：" + String.join(" | ", report.mistakes()))
                .isGreaterThanOrEqualTo(0.85);
        assertThat(report.correct()).isEqualTo(report.total() - report.mistakes().size());
        for (String scene : SupervisorScenes.ORDER) {
            assertThat(report.sceneTotals().get(scene)).isGreaterThanOrEqualTo(10);
        }
    }
}
