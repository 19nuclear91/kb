package com.zhishiku.kb.app.service.conflict;

/** 只处理原检查身份；实现不得为已登记发送意图的比较对重新调用模型。 */
@FunctionalInterface
public interface ConflictCheckRunner {
    void run(long checkId);
}
