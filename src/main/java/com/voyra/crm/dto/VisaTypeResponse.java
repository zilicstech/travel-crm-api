package com.voyra.crm.dto;

import com.voyra.crm.enums.VisaTypeScope;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "One configured visa type")
public class VisaTypeResponse {

    @Schema(example = "vt-tourist")
    private String id;

    @Schema(example = "Tourist")
    private String name;

    @Schema(example = "ALL")
    private VisaTypeScope scope;

    @Schema(description = "Selected countries when scope is COUNTRIES, empty for ALL", example = "[]")
    private List<String> countries;

    @Schema(example = "0")
    private int sortOrder;

    @Schema(example = "true")
    private boolean active;
}
