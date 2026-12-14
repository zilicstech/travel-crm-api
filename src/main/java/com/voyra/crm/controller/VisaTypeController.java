package com.voyra.crm.controller;

import com.voyra.crm.dto.VisaTypeRequest;
import com.voyra.crm.dto.VisaTypeResponse;
import com.voyra.crm.service.VisaTypeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Configured visa types (ALL countries or selected countries). Agents read them; only the owner edits. */
@RestController
@RequestMapping("/api/visa-types")
@RequiredArgsConstructor
@Tag(name = "Visa types", description = "Configured visa types for all or selected countries")
@PreAuthorize("hasAnyRole('AGENCY_OWNER', 'AGENT')")
public class VisaTypeController {

    private final VisaTypeService service;

    @GetMapping
    @Operation(summary = "List active visa types",
            description = "All active visa types, or only those applicable to the given country.")
    public ResponseEntity<List<VisaTypeResponse>> list(@RequestParam(value = "country", required = false) String country) {
        return ResponseEntity.ok(service.list(country));
    }

    @PostMapping
    @PreAuthorize("hasRole('AGENCY_OWNER')")
    @Operation(summary = "Add a visa type", description = "Owner-only. Re-adding a removed visa type restores it.")
    public ResponseEntity<VisaTypeResponse> create(@Valid @RequestBody VisaTypeRequest request) {
        return ResponseEntity.ok(service.create(request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('AGENCY_OWNER')")
    @Operation(summary = "Edit a visa type", description = "Owner-only.")
    public ResponseEntity<VisaTypeResponse> update(@PathVariable String id, @Valid @RequestBody VisaTypeRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('AGENCY_OWNER')")
    @Operation(summary = "Remove a visa type", description = "Owner-only. Existing visa cases keep their visa type.")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
