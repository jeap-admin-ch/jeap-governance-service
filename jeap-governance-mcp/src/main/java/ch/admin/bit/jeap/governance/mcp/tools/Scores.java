package ch.admin.bit.jeap.governance.mcp.tools;

import ch.admin.bit.jeap.governance.reportdata.ReportingScore;

import java.util.List;

final class Scores {

    private Scores() {
    }

    /** @param scores the scores, oldest first */
    static Integer latest(List<ReportingScore> scores) {
        return scores.isEmpty() ? null : scores.getLast().getScore();
    }

    static List<DailyScore> history(List<ReportingScore> scores) {
        return scores.stream().map(score -> new DailyScore(score.getDay(), score.getScore())).toList();
    }
}
