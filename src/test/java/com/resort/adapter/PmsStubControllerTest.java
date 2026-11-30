package com.resort.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** C-18 的 Web 层测试：recordType 由请求决定（不再写死 ROOM_CHANGE），非法类型 400。 */
@WebMvcTest(PmsStubController.class)
@Import(StubPmsInterface.class)
@ActiveProfiles("test")
class PmsStubControllerTest {

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest(name = "recordType = {0}")
    @ValueSource(strings = {"BOOKING", "ROOM_CHANGE"})
    @DisplayName("TC-NFR-06：两种记录类型都原样接收，返回的 recordType 与请求一致")
    void bothRecordTypesAreAccepted(String type) throws Exception {
        mvc.perform(post("/api/pms/records").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordType\":\"" + type + "\",\"payload\":{\"roomId\":1}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data.recordType").value(type))
                .andExpect(jsonPath("$.data.direction").value("INBOUND"))
                .andExpect(jsonPath("$.data.synced").value(true));
    }

    @Test
    @DisplayName("TC-NFR-06：未知类型、缺 payload → 400 VALIDATION_ERROR")
    void invalidRecordIsRejected() throws Exception {
        mvc.perform(post("/api/pms/records").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordType\":\"INVOICE\",\"payload\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
        mvc.perform(post("/api/pms/records").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordType\":\"BOOKING\"}"))
                .andExpect(status().isBadRequest());
    }
}
