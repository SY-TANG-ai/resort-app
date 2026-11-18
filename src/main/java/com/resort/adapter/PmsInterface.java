package com.resort.adapter;

import java.util.Map;

/** NFR-06 的 PMS interface set。真实 PMS 可选接入，空壳阶段用 Stub。 */
public interface PmsInterface {

    Object record(String recordType, Map<String, Object> payload);
}
