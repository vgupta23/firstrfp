package com.rfiportal.vendor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "vendor_owners")
public class Owner {

    @Id
    private UUID id;

    private String name;

    private String title;

    @Column(name = "ownership_percent")
    private BigDecimal ownershipPercent;

    protected Owner() {}

    public Owner(String name, String title, BigDecimal ownershipPercent) {
        this.id = UUID.randomUUID();
        this.name = name;
        this.title = title;
        this.ownershipPercent = ownershipPercent;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getTitle() { return title; }
    public BigDecimal getOwnershipPercent() { return ownershipPercent; }
}
