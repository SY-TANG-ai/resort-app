package com.resort.adapter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PMS 的占位实现（Owner：成员 3）：不连真实 PMS，把两个方向的记录都存在内存日志里，结果可重复。
 * 真实 PMS 在 DS 里是可选的，所以 dev / test / cloud 都用它；以后接真实 PMS 时新增一个实现类按 profile 替换即可。
 */
@Service
public class StubPmsInterface implements PmsInterface {

    private static final Logger log = LoggerFactory.getLogger(StubPmsInterface.class);
    private static final int LOG_LIMIT = 200;

    /** 一条 PMS 记录。direction = OUTBOUND（本系统发给 PMS）或 INBOUND（PMS 发来）。 */
    public record PmsRecord(int recordId, String direction, String recordType, Map<String, Object> payload) {
    }

    private final List<PmsRecord> records = new ArrayList<>();
    private int nextId = 1;

    @Override
    public Object record(String recordType, Map<String, Object> payload) {
        return store("OUTBOUND", recordType, payload);
    }

    @Override
    public Object receiveRecord(String recordType, Map<String, Object> payload) {
        return store("INBOUND", recordType, payload);
    }

    /** 测试用：已记录的全部 PMS 记录。 */
    public synchronized List<PmsRecord> records() {
        return new ArrayList<>(records);
    }

    public synchronized void clear() {
        records.clear();
    }

    private synchronized Map<String, Object> store(String direction, String recordType, Map<String, Object> payload) {
        PmsInterface.checkType(recordType);
        if (payload == null) {
            throw new IllegalArgumentException("payload 不能为空");
        }
        if (records.size() >= LOG_LIMIT) {
            records.remove(0);
        }
        PmsRecord saved = new PmsRecord(nextId++, direction, recordType, new LinkedHashMap<>(payload));
        records.add(saved);
        log.info("pms.stub direction={} recordType={} recordId={} keys={}",
                direction, recordType, saved.recordId(), payload.keySet());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("recordType", recordType);
        result.put("synced", true);
        result.put("direction", direction);
        result.put("recordId", saved.recordId());
        return result;
    }
}
