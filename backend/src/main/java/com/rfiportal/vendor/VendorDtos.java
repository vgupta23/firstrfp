package com.rfiportal.vendor;

import com.rfiportal.vendor.VendorRegistrationRequest.Address;
import com.rfiportal.vendor.VendorRegistrationRequest.OwnerInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** API shapes for vendors. The full tax id is never part of any of them; only the last four characters. */
public final class VendorDtos {

    private VendorDtos() {}

    public record ProfileUpdate(
            @NotBlank @Size(max = 255) String legalName,
            @Size(max = 255) String dba,
            @NotBlank @jakarta.validation.constraints.Pattern(
                    regexp = "LLC|CORPORATION|PARTNERSHIP|SOLE_PROPRIETOR|OTHER") String entityType,
            @Size(max = 16) String duns,
            @Min(1800) @Max(2100) Integer yearEstablished,
            @Size(max = 32) String employeeRange,
            @Size(max = 16) String naics,
            @Size(max = 255) String website,
            @NotNull @Valid Address registeredAddress,
            @Valid Address mailingAddress,
            @NotEmpty @Size(max = 10) List<@NotNull @Valid OwnerInput> owners,
            @NotNull @Valid Authority competentAuthority) {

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

    public record Authority(
            @NotBlank @Size(max = 100) String firstName,
            @NotBlank @Size(max = 100) String lastName,
            @NotBlank @Size(max = 100) String title,
            @NotBlank @Size(max = 32) String phone) {}

    public record DecisionRequest(@Size(max = 4000) String note) {}

    /** Qualify/pre-vet body: an optional note and an optional ISO-instant expiry (default: now + configured months). */
    public record QualifyRequest(@Size(max = 4000) String note, Instant qualifiedUntil) {}

    public record OwnerResponse(String name, String title, BigDecimal ownershipPercent) {}

    public record DocumentResponse(UUID id, DocumentType docType, String fileName, String contentType, Long sizeBytes,
            Instant uploadedAt, boolean current) {}

    public record VendorSummary(UUID id, String legalName, String contactEmail, VendorStatus status,
            String decisionNote, String taxIdLast4, Instant createdAt, Instant updatedAt, Instant qualifiedUntil,
            Instant expiredAt) {
        static VendorSummary from(Vendor v) {
            return new VendorSummary(v.getId(), v.getLegalName(), v.getContactEmail(), v.getStatus(),
                    v.getDecisionNote(), v.getTaxIdLast4(), v.getCreatedAt(), v.getUpdatedAt(), v.getQualifiedUntil(),
                    v.getExpiredAt());
        }
    }

    public record VendorResponse(UUID id, String legalName, String dba, String contactEmail, String entityType,
            String taxIdLast4, String duns, Integer yearEstablished, String employeeRange, String naics,
            String website, Map<String, Object> addresses, List<OwnerResponse> owners, Authority competentAuthority,
            VendorStatus status, String decisionNote, List<DocumentResponse> documents, Instant qualifiedUntil,
            Instant expiredAt) {

        static VendorResponse from(Vendor v, List<VendorDocument> docsNewestFirst) {
            java.util.Set<DocumentType> seen = new java.util.HashSet<>();
            List<DocumentResponse> docs = docsNewestFirst.stream()
                    .map(d -> new DocumentResponse(d.getId(), d.getDocType(), d.getFileName(), d.getContentType(),
                            d.getSizeBytes(), d.getUploadedAt(), seen.add(d.getDocType())))
                    .toList();
            return new VendorResponse(v.getId(), v.getLegalName(), v.getDba(), v.getContactEmail(),
                    v.getEntityType(), v.getTaxIdLast4(), v.getDuns(), v.getYearEstablished(), v.getEmployeeRange(),
                    v.getNaics(), v.getWebsite(), Map.copyOf(v.getProfile()),
                    v.getOwners().stream()
                            .map(o -> new OwnerResponse(o.getName(), o.getTitle(), o.getOwnershipPercent())).toList(),
                    new Authority(v.getCaFirstName(), v.getCaLastName(), v.getCaTitle(), v.getCaPhone()),
                    v.getStatus(), v.getDecisionNote(), docs, v.getQualifiedUntil(), v.getExpiredAt());
        }
    }
}
