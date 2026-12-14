package ch.admin.bit.jeap.governance.mcp.tools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ResultPageTest {

    private static final Source SOURCE = new Source("governance", null, null);

    @Test
    void firstPage_pointsToTheNextOffset() {
        ResultPage<String> page = ResultPage.of(List.of("a", "b", "c"), 0, 2, SOURCE);

        assertThat(page.items()).containsExactly("a", "b");
        assertThat(page.total()).isEqualTo(3);
        assertThat(page.nextOffset()).isEqualTo(2);
    }

    @Test
    void lastPage_hasNoNextOffset() {
        ResultPage<String> page = ResultPage.of(List.of("a", "b", "c"), 2, 2, SOURCE);

        assertThat(page.items()).containsExactly("c");
        assertThat(page.nextOffset()).isNull();
    }

    @Test
    void pageBeyondTheEnd_isEmptyWithoutNextOffset() {
        ResultPage<String> page = ResultPage.of(List.of("a"), 5, 2, SOURCE);

        assertThat(page.items()).isEmpty();
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.nextOffset()).isNull();
    }
}
