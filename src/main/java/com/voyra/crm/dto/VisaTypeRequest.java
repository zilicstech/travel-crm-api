package com.voyra.crm.dto;

import com.voyra.crm.enums.VisaTypeScope;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Adds or edits a configured visa type")
public class VisaTypeRequest {

    @NotBlank(message = "Visa type name is required")
    @Size(max = 50, message = "Visa type name must be 50 characters or fewer")
    @Schema(description = "Display name of the visa type", example = "Tourist")
    private String name;

    @NotNull(message = "Pick all countries or selected countries")
    @Schema(description = "ALL (every country) or COUNTRIES (selected countries)", example = "ALL")
    private VisaTypeScope scope;

    @Schema(description = "Selected country names when scope is COUNTRIES; ignored for ALL", example = "[\"United Arab Emirates\", \"Oman\"]")
    private List<String> countries;
}
