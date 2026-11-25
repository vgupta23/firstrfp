package com.rfiportal.vendor;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

public record VendorRegistrationRequest(
        @NotBlank @Size(max = 255) String legalName,
        @Size(max = 255) String dba,
        @NotBlank @Pattern(regexp = "LLC|CORPORATION|PARTNERSHIP|SOLE_PROPRIETOR|OTHER") String entityType,
        @NotBlank @Pattern(regexp = "[0-9A-Za-z -]{5,20}") String taxId,
        @Size(max = 16) String duns,
        @Min(1800) @Max(2100) Integer yearEstablished,
        @Size(max = 32) String employeeRange,
        @Size(max = 16) String naics,
        @Size(max = 255) String website,
        @NotNull @Valid Address registeredAddress,
        @Valid Address mailingAddress,
        @NotEmpty @Size(max = 10) List<@NotNull @Valid OwnerInput> owners,
        @NotNull @Valid CompetentAuthority competentAuthority) {

    public record Address(
            @NotBlank @Size(max = 255) String line1,
            @Size(max = 255) String line2,
            @NotBlank @Size(max = 100) String city,
            @NotBlank @Size(max = 100) String state,
            @NotBlank @Size(max = 20) String postalCode,
            @NotBlank @Size(max = 100) String country) {}

    public record OwnerInput(
            @NotBlank @Size(max = 255) String name,
            @NotBlank @Size(max = 100) String title,
            @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal ownershipPercent) {}

    public record CompetentAuthority(
            @NotBlank @Size(max = 100) String firstName,
            @NotBlank @Size(max = 100) String lastName,
            @NotBlank @Size(max = 100) String title,
            @NotBlank @Size(max = 32) String phone,
            @NotBlank @Email @Size(max = 320) String email) {}

    @JsonIgnore
    @AssertTrue(message = "tax id must contain at least 5 letters or digits")
    public boolean isTaxIdLongEnough() {
        return taxId == null || TaxIdConverter.normalise(taxId).length() >= 5;
    }

    @JsonIgnore
    @AssertTrue(message = "ownership percentages must total at most 100")
    public boolean isOwnershipTotalValid() {
        if (owners == null) {
            return true;
        }
        BigDecimal total = owners.stream()
                .map(o -> o == null || o.ownershipPercent() == null ? BigDecimal.ZERO : o.ownershipPercent())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return total.compareTo(BigDecimal.valueOf(100)) <= 0;
    }
}
