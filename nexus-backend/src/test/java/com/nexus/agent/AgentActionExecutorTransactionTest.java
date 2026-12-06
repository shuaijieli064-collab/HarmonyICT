package com.nexus.agent;

import com.nexus.agent.service.impl.AgentActionExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * P2-10：Agent 编排长事务防护——executeAuthorized 必须无外层 @Transactional。
 *
 * 为什么：外层事务下，executeOne 调用的内层 service（REQUIRED 传播加入同一事务）
 * 抛异常时即使被 catch，事务也已标记 rollback-only，单条动作失败会污染整批动作
 * （提交时 UnexpectedRollbackException，全部回滚）。去掉外层事务后每条动作靠
 * 内层 service 自带事务原子执行，失败只影响自身。
 */
class AgentActionExecutorTransactionTest {

    @Test
    void executeAuthorizedMustNotOpenOuterTransaction() throws Exception {
        Method method = AgentActionExecutor.class.getMethod("executeAuthorized", Long.class, Long.class);

        assertNotNull(method, "executeAuthorized(Long, Long) 方法应存在");
        assertFalse(method.getDeclaringClass().isAnnotationPresent(Transactional.class),
                "executeAuthorized 所在类不应声明 @Transactional");
        assertFalse(method.isAnnotationPresent(Transactional.class),
                "executeAuthorized 不应声明 @Transactional（外层事务会导致 rollback-only 污染整批动作）");
    }
}