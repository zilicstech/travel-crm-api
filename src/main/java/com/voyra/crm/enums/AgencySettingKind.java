package com.voyra.crm.enums;

/** serviceType is set on the entity only when kind is SERVICE_PREFERENCE (or, historically, SUPPLIER). */
public enum AgencySettingKind {
    LEAD_SOURCE, TRAVEL_CATEGORY, DOCUMENT_TYPE, SERVICE_PREFERENCE,

    /** The sub-categories a Miscellaneous service or booking picks from (railway ticket, insurance, SIM card); none seeded. */
    MISC_CATEGORY,

    /** Airlines the agency added to the known ones, and its hotels: names anyone typing a voucher may add ("saved names"). */
    AIRLINE, HOTEL,

    /**
     * @deprecated Suppliers are now real records at {@code entity.Vendor} / {@code /api/vendors}.
     * This constant survives for one release only, as a read-only compatibility shim -
     * {@code AgencySettingService} proxies {@code list(SUPPLIER, ...)} to
     * {@code VendorService.listAsLegacySettings} and rejects every write with this kind. Remove
     * once every caller of {@code GET /api/agency/settings?kind=SUPPLIER} is repointed at
     * {@code /api/vendors}.
     */
    @Deprecated
    SUPPLIER;

    /** Added in place by whoever is typing a voucher, not only the owner (client 2026-12-21). */
    public boolean isSavedName() {
        return this == AIRLINE || this == HOTEL;
    }
}
