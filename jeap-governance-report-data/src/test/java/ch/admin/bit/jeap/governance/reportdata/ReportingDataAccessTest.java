package ch.admin.bit.jeap.governance.reportdata;

import ch.admin.bit.jeap.governance.domain.ComponentType;
import ch.admin.bit.jeap.governance.domain.System;
import ch.admin.bit.jeap.governance.domain.SystemComponent;
import ch.admin.bit.jeap.governance.domain.SystemComponentRepository;
import ch.admin.bit.jeap.governance.domain.SystemRepository;
import ch.admin.bit.jeap.governance.domain.rule.GracePeriodComponentEntry;
import ch.admin.bit.jeap.governance.domain.rule.RuleConformanceRateRepository;
import ch.admin.bit.jeap.governance.domain.rule.RuleRepository;
import ch.admin.bit.jeap.governance.domain.rule.RuleStateRepository;
import ch.admin.bit.jeap.governance.domain.rule.SystemRuleConformanceRateRepository;
import ch.admin.bit.jeap.governance.domain.score.ComponentScoreRepository;
import ch.admin.bit.jeap.governance.domain.score.SystemScoreRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.util.ReflectionTestUtils.setField;

@ExtendWith(MockitoExtension.class)
class ReportingDataAccessTest {

    @Mock
    private SystemScoreRepository systemScoreRepository;
    @Mock
    private ComponentScoreRepository componentScoreRepository;
    @Mock
    private RuleRepository ruleRepository;
    @Mock
    private RuleStateRepository ruleStateRepository;
    @Mock
    private RuleConformanceRateRepository ruleConformanceRateRepository;
    @Mock
    private SystemRuleConformanceRateRepository systemRuleConformanceRateRepository;
    @Mock
    private SystemRepository systemRepository;
    @Mock
    private SystemComponentRepository systemComponentRepository;

    @InjectMocks
    private ReportingDataAccess dataAccess;

    @Test
    void findIgnoredComponentIds_asksForTheIgnoredTypesOnly_withoutLoadingTheSystems() {
        when(systemComponentRepository.findIdsByTypes(List.of(ComponentType.GATEWAY))).thenReturn(List.of(2L, 5L));

        assertThat(dataAccess.findIgnoredComponentIds()).containsExactlyInAnyOrder(2L, 5L);
        verifyNoInteractions(systemRepository);
    }

    @Test
    void findGracePeriodComponents_delegatesToRuleStateRepository() {
        GracePeriodComponentEntry entry = mock(GracePeriodComponentEntry.class);
        when(ruleStateRepository.findGracePeriodComponents()).thenReturn(List.of(entry));

        assertThat(dataAccess.findGracePeriodComponents()).containsExactly(entry);
    }

    private static SystemComponent component(String name, ComponentType type, Long id) {
        SystemComponent component = SystemComponent.builder().name(name).type(type).build();
        setField(component, "id", id);
        return component;
    }
}
