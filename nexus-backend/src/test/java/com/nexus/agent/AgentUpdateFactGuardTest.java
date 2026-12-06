package com.nexus.agent;

import com.nexus.agent.service.impl.AgentActionGuard;
import com.nexus.agent.service.impl.AgentCapabilityCatalog;
import com.nexus.common.exception.BizException;
import com.nexus.common.result.ResultCode;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * P1-7：update_fact 缺 factId 必须被守卫拒绝——否则编排器审计构建处
 * Long.valueOf("null") 抛 NumberFormatException，整个 run 被标 failed。
 */
class AgentUpdateFactGuardTest {

    private static final long USER_ID = 42L;

    private final AgentActionGuard guard =
            new AgentActionGuard(new AgentCapabilityCatalog());

    @Test
    void missingFactIdIsRejectedWithParamInvalid() {
        BizException ex = assertThrows(BizException.class,
                () -> guard.validate("update_fact", "L2", USER_ID,
                        Map.of("objectValue", "2027-01-01"), Set.of(1L)));

        assertEquals(ResultCode.PARAM_INVALID.getCode(), ex.getResultCode().getCode());
    }

    @Test
    void stringNullFactIdIsRejected() {
        // LLM 产出 payload 里可能出现字面量 "null"（String.valueOf(null) 的产物）
        BizException ex = assertThrows(BizException.class,
                () -> guard.validate("update_fact", "L2", USER_ID,
                        Map.of("factId", "null", "objectValue", "2027-01-01"), Set.of(1L)));

        assertEquals(ResultCode.PARAM_INVALID.getCode(), ex.getResultCode().getCode());
    }

    @Test

    void emptyPayloadUpdateFactIsAlsoRejected() {
        assertThrows(BizException.class,
                () -> guard.validate("update_fact", "L2", USER_ID, Map.of(), Set.of(1L)));
    }

    @Test
    void validFactIdStillPasses() {
        guard.validate("update_fact", "L2", USER_ID,
                Map.of("factId", 1L, "objectValue", "2027-01-01"), Set.of(1L));
    }
}