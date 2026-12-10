package com.resort.system;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class RoomTypeCatalogueTest {
    @Autowired
    private MockMvc mvc;

    @Test
    void publicDetailsIncludeImagesAndEveryAmenity() throws Exception {
        for (String type : new String[]{"Standard", "Deluxe", "Suite"}) {
            mvc.perform(get("/api/room-types/{roomType}", type))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.data.roomType").value(type))
                    .andExpect(jsonPath("$.data.areaSqm").isNumber())
                    .andExpect(jsonPath("$.data.images.length()").value(2))
                    .andExpect(jsonPath("$.data.amenities.length()").value(18))
                    .andExpect(jsonPath("$.data.amenities[0].available").value(true));
        }
    }

    @Test
    void unknownRoomTypeReturnsNotFoundEnvelope() throws Exception {
        mvc.perform(get("/api/room-types/{roomType}", "Unknown"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }
}
