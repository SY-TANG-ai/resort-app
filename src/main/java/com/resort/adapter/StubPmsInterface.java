package com.resort.adapter;

import com.resort.web.StubFixtures;
import org.springframework.stereotype.Service;

import java.util.Map;

/** PMS 同步的占位实现。 */
@Service
public class StubPmsInterface implements PmsInterface {

    @Override
    public Object record(String recordType, Map<String, Object> payload) {
        return StubFixtures.payload("C-18");
    }
}
