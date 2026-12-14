package com.voyra.crm.controller;

import com.voyra.crm.config.SecurityConfig;
import com.voyra.crm.dto.VisaTypeRequest;
import com.voyra.crm.enums.UserType;
import com.voyra.crm.enums.VisaTypeScope;
import com.voyra.crm.security.JwtAuthenticationFilter;
import com.voyra.crm.security.JwtService;
import com.voyra.crm.security.RestAuthenticationEntryPoint;
import com.voyra.crm.service.VisaTypeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static com.voyra.crm.controller.WebTestSupport.as;
import static com.voyra.crm.controller.WebTestSupport.json;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(VisaTypeController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtService.class, RestAuthenticationEntryPoint.class})
class VisaTypeControllerWebTest {

    private static final String BODY = "{\"name\":\"Golden Visa\",\"scope\":\"COUNTRIES\",\"countries\":[\"United Arab Emirates\"]}";

    @Autowired private MockMvc mvc;
    @MockBean private VisaTypeService service;

    @Test
    void ownerAndAgentReadVisaTypes() throws Exception {
        mvc.perform(get("/api/visa-types").param("country", "Kenya").with(as(UserType.AGENT))).andExpect(status().isOk());
        mvc.perform(get("/api/visa-types").with(as(UserType.AGENCY_OWNER))).andExpect(status().isOk());
        verify(service).list("Kenya");
        verify(service).list(null);
    }

    @Test
    void onlyOwnerCreatesUpdatesAndDeletes() throws Exception {
        mvc.perform(json(post("/api/visa-types"), BODY).with(as(UserType.AGENT))).andExpect(status().isForbidden());
        mvc.perform(json(put("/api/visa-types/VT1"), BODY).with(as(UserType.AGENT))).andExpect(status().isForbidden());
        mvc.perform(delete("/api/visa-types/VT1").with(as(UserType.AGENT))).andExpect(status().isForbidden());
        mvc.perform(get("/api/visa-types").with(as(UserType.ACCOUNTANT))).andExpect(status().isForbidden());
        verifyNoInteractions(service);

        mvc.perform(json(post("/api/visa-types"), BODY).with(as(UserType.AGENCY_OWNER))).andExpect(status().isOk());
        mvc.perform(json(put("/api/visa-types/VT1"), BODY).with(as(UserType.AGENCY_OWNER))).andExpect(status().isOk());
        mvc.perform(delete("/api/visa-types/VT1").with(as(UserType.AGENCY_OWNER))).andExpect(status().isNoContent());

        VisaTypeRequest expected = VisaTypeRequest.builder()
                .name("Golden Visa").scope(VisaTypeScope.COUNTRIES).countries(List.of("United Arab Emirates")).build();
        verify(service).create(expected);
        verify(service).update(eq("VT1"), eq(expected));
        verify(service).delete("VT1");
    }

    @Test
    void validatesVisaTypePayload() throws Exception {
        mvc.perform(json(post("/api/visa-types"), "{\"name\":\"" + "x".repeat(51) + "\"}").with(as(UserType.AGENCY_OWNER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details.errors.name").value("Visa type name must be 50 characters or fewer"))
                .andExpect(jsonPath("$.details.errors.scope").value("Pick all countries or selected countries"));
        verifyNoInteractions(service);
    }
}
