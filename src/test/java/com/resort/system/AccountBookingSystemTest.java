package com.resort.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resort.adapter.StubMailSender;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class AccountBookingSystemTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired StubMailSender mail;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    void unverifiedAccountCannotSignInAndVerificationCodeIsSingleUse() throws Exception {
        String email = "account-system@example.test";
        var credentials = Map.of("email", email, "password", "Verified@123");
        mvc.perform(postJson("/api/account/register", credentials)).andExpect(jsonPath("$.ok").value(true));
        mvc.perform(postJson("/api/account/login", credentials))
                .andExpect(jsonPath("$.error.code").value("EMAIL_NOT_VERIFIED"));

        var verification = Map.of("email", email, "code", latestCode(email));
        mvc.perform(postJson("/api/account/verify", verification)).andExpect(jsonPath("$.ok").value(true));
        mvc.perform(postJson("/api/account/verify", verification))
                .andExpect(jsonPath("$.error.code").value("INVALID_ACCOUNT_CODE"));
        mvc.perform(postJson("/api/account/login", credentials))
                .andExpect(jsonPath("$.data.active").value(false));
        mvc.perform(postJson("/api/account/reset-request", Map.of("email", email))).andExpect(jsonPath("$.ok").value(true));
        mvc.perform(postJson("/api/account/reset", Map.of("email", email, "code", latestCode(email),
                "password", "Replacement@123"))).andExpect(jsonPath("$.ok").value(true));
        mvc.perform(postJson("/api/account/login", credentials))
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
        mvc.perform(postJson("/api/account/login", Map.of("email", email, "password", "Replacement@123")))
                .andExpect(jsonPath("$.ok").value(true));
    }

    @Test
    void guestCanSearchButOnlyOwnerCanBookViewPayAndCancel() throws Exception {
        var guest = login("guest@example.test");
        var member = login("member@example.test");
        LocalDate arrival = LocalDate.now().plusDays(31);
        String departure = arrival.plusDays(1).toString();
        mvc.perform(get("/api/rooms/search").param("checkIn", arrival.toString())
                .param("checkOut", departure).param("roomCount", "1")).andExpect(jsonPath("$.ok").value(true));

        var booking = Map.of("name", "Different Guest", "identityNumber", "ACCOUNT-TEST-ID",
                "phone", "13812345678", "email", "staying@example.test", "roomType", "Standard",
                "roomCount", 1, "checkIn", arrival.toString(), "checkOut", departure);
        mvc.perform(postJson("/api/bookings", booking)).andExpect(jsonPath("$.error.code").value("NOT_LOGGED_IN"));
        var created = mvc.perform(postJson("/api/bookings", booking).session(guest))
                .andExpect(jsonPath("$.ok").value(true)).andReturn();
        var order = json.readTree(created.getResponse().getContentAsString()).get("data");
        String no = order.get("bookingNo").asText();
        var payment = Map.of("bookingNo", no, "method", "Alipay", "amount", order.get("total").asInt());
        mvc.perform(get("/api/bookings").session(guest)).andExpect(jsonPath("$.data[0].bookingNo").value(no));
        mvc.perform(get("/api/bookings/" + no).session(member)).andExpect(jsonPath("$.error.code").value("BOOKING_NOT_FOUND"));
        mvc.perform(post("/api/bookings/" + no + "/cancel").session(member))
                .andExpect(jsonPath("$.error.code").value("BOOKING_NOT_FOUND"));
        mvc.perform(postJson("/api/payments", payment).session(member))
                .andExpect(jsonPath("$.error.code").value("BOOKING_NOT_FOUND"));
        var paid = mvc.perform(postJson("/api/payments", payment).session(guest))
                .andExpect(jsonPath("$.data.processed").value(true)).andReturn();
        String paymentId = json.readTree(paid.getResponse().getContentAsString()).get("data").get("paymentId").asText();
        mvc.perform(get("/api/payments/" + paymentId + "/query").session(member))
                .andExpect(jsonPath("$.error.code").value("PAYMENT_NOT_FOUND"));
        mvc.perform(postJson("/api/payments", payment).session(guest))
                .andExpect(jsonPath("$.error.code").value("PAYMENT_NOT_ALLOWED"));
        mvc.perform(post("/api/bookings/" + no + "/cancel").session(guest))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        mvc.perform(postJson("/api/bookings", booking).session(member))
                .andExpect(jsonPath("$.data.total").value((int) (order.get("total").asInt() * 0.9)));
        mvc.perform(post("/api/account/logout").session(guest)).andExpect(jsonPath("$.ok").value(true));
        mvc.perform(get("/api/bookings").session(guest)).andExpect(jsonPath("$.error.code").value("NOT_LOGGED_IN"));
    }

    @Test
    void savedGuestProfilesArePrivateAndEncryptedAtRest() throws Exception {
        String path = "/api/account/guest-profiles";
        var owner = login("guest@example.test");
        var other = login("member@example.test");
        var details = Map.of("name", "Saved Guest", "identityNumber", "PRIVATE-GUEST-ID",
                "phone", "13812345678", "email", "saved-guest@example.test");
        mvc.perform(get(path)).andExpect(jsonPath("$.error.code").value("NOT_LOGGED_IN"));
        mvc.perform(postJson(path, details)).andExpect(jsonPath("$.error.code").value("NOT_LOGGED_IN"));
        mvc.perform(get(path).session(owner))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.details.name == 'Jordan Lee')]").isNotEmpty());
        mvc.perform(postJson(path, details).session(owner))
                .andExpect(jsonPath("$.data.details.identityNumber").value("PRIVATE-GUEST-ID"));
        mvc.perform(get(path).session(owner))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data[?(@.details.name == 'Saved Guest')]").isNotEmpty());
        mvc.perform(get(path).session(other))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[?(@.details.name == 'Saved Guest')]").isEmpty());
        var stored = jdbc.queryForList("SELECT encrypted_details FROM account_guest_profile WHERE account_id = 102", String.class);
        org.junit.jupiter.api.Assertions.assertTrue(stored.stream()
                .noneMatch(value -> value.contains("PRIVATE-GUEST-ID") || value.contains("Jordan Lee")));
    }

    @Test
    void mixedRoomTypesUseOneQuoteOneGuestAndOnePayment() throws Exception {
        var session = login("guest@example.test");
        var arrival = LocalDate.now().plusDays(35);
        var selections = java.util.List.of(Map.of("roomType", "Standard", "roomCount", 2),
                Map.of("roomType", "Deluxe", "roomCount", 1));
        var quotePayload = Map.of("checkIn", arrival.toString(), "checkOut", arrival.plusDays(2).toString(),
                "selections", selections);
        var quoteResponse = mvc.perform(postJson("/api/bookings/quote", quotePayload).session(session))
                .andExpect(jsonPath("$.data.roomLines.length()").value(2)).andReturn();
        int total = json.readTree(quoteResponse.getResponse().getContentAsString()).get("data").get("total").asInt();
        Map<String, Object> order = new java.util.HashMap<>(quotePayload);
        order.putAll(Map.of("name", "Mixed Stay", "identityNumber", "MIXED-STAY-ID", "phone", "13812345678",
                "email", "mixed@example.test", "expectedTotal", total + 1));
        mvc.perform(postJson("/api/bookings", order).session(session))
                .andExpect(jsonPath("$.error.code").value("QUOTE_CHANGED"));
        order.put("expectedTotal", total);
        var created = mvc.perform(postJson("/api/bookings", order).session(session))
                .andExpect(jsonPath("$.data.total").value(total)).andReturn();
        String reference = json.readTree(created.getResponse().getContentAsString()).get("data").get("bookingNo").asText();
        mvc.perform(get("/api/bookings/" + reference).session(session))
                .andExpect(jsonPath("$.data.roomLines.length()").value(2));
        Integer id = jdbc.queryForObject("SELECT booking_id FROM booking b JOIN guest g ON b.guest_id = g.guest_id "
                + "WHERE g.identity_number = ?", Integer.class, "MIXED-STAY-ID");
        org.junit.jupiter.api.Assertions.assertEquals(6, jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking_night WHERE booking_id = ?", Integer.class, id));
        mvc.perform(postJson("/api/payments", Map.of("bookingNo", reference, "method", "Alipay", "amount", total))
                .session(session)).andExpect(jsonPath("$.data.processed").value(true));
        org.junit.jupiter.api.Assertions.assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment WHERE booking_id = ?", Integer.class, id));
        mvc.perform(postJson("/api/bookings/quote", Map.of("checkIn", arrival.toString(),
                "checkOut", arrival.plusDays(2).toString(), "selections",
                java.util.List.of(Map.of("roomType", "Standard", "roomCount", 100)))).session(session))
                .andExpect(jsonPath("$.error.code").value("ROOM_UNAVAILABLE"));
    }

    @Test
    void roomGridKeepsCheckedOutGuestHistory() throws Exception {
        var signedIn = mvc.perform(postJson("/api/staff/login", Map.of("username", "admin", "password", "Admin@123")))
                .andExpect(jsonPath("$.ok").value(true)).andReturn();
        var staff = (MockHttpSession) signedIn.getRequest().getSession(false);
        var response = mvc.perform(get("/api/admin/rooms").param("from", "2026-12-04")
                .param("to", "2026-12-04").session(staff)).andExpect(jsonPath("$.ok").value(true)).andReturn();
        var rows = json.readTree(response.getResponse().getContentAsString()).path("data");
        String guestName = jdbc.queryForObject("SELECT name FROM guest WHERE guest_id = 104", String.class);
        boolean stayed = false;
        boolean empty = false;
        for (var row : rows) {
            if (row.path("roomNumber").asText().equals("D-203")) {
                stayed = row.path("status").asText().equals("STAYED") && row.path("guestName").asText().equals(guestName);
            }
            if (row.path("roomNumber").asText().equals("D-210")) empty = row.path("status").asText().equals("PAST");
        }
        org.junit.jupiter.api.Assertions.assertTrue(stayed && empty);
    }

    private String latestCode(String email) {
        var letters = mail.outbox().stream().filter(letter -> letter.to().equals(email)).toList();
        return letters.get(letters.size() - 1).body().lines().findFirst().orElseThrow().split(": ")[1];
    }

    private MockHttpSession login(String email) throws Exception {
        var result = mvc.perform(postJson("/api/account/login", Map.of("email", email, "password", "Member@123")))
                .andExpect(jsonPath("$.ok").value(true)).andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postJson(String path, Map<?, ?> body)
            throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }
}
