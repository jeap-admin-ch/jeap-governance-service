package ch.admin.bit.jeap.governance.reportdata;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RuleCommentTest {

    @Test
    void noComment() {
        assertThat(RuleComment.of(null)).isEqualTo(new RuleComment(null, List.of()));
        assertThat(RuleComment.of("  \n ")).isEqualTo(new RuleComment(null, List.of()));
    }

    @Test
    void singleLine_isTheSummaryWithoutDetails() {
        assertThat(RuleComment.of("Signature is not enforced")).isEqualTo(new RuleComment("Signature is not enforced", List.of()));
    }

    @Test
    void furtherLines_areTheDetails_blankOnesLeftOut() {
        assertThat(RuleComment.of("Calls without a JWT bearer token:\n'GET /a'\n\n  'POST /b'  \r\n'PUT /c'\n"))
                .isEqualTo(new RuleComment("Calls without a JWT bearer token:", List.of("'GET /a'", "'POST /b'", "'PUT /c'")));
    }

    @Test
    void markdownAndHtml_arePassedOnAsText() {
        assertThat(RuleComment.of("**bold** <b>x</b>\n- [link](http://x)"))
                .isEqualTo(new RuleComment("**bold** <b>x</b>", List.of("- [link](http://x)")));
    }
}
