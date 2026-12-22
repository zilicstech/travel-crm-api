package com.voyra.crm.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.voyra.crm.dto.BookingActivityResponse;
import com.voyra.crm.dto.BookingDocumentResponse;
import com.voyra.crm.dto.BookingResponse;
import com.voyra.crm.dto.CancellationDetailResponse;
import com.voyra.crm.dto.CancellationRowResponse;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Another agent's booking never carries cost, profit or supplier money (owner ruling 2026-12-21). */
class BookingViewOnlyTest {

    /** Amounts and rates another agent may see: what the client is charged, has paid, or gets back. */
    private static final Set<String> CLIENT_MONEY = Set.of("sellingPrice", "sellingRate", "uninvoicedPrice", "invoicedTotalInr", "receivedTotalInr",
            "refundedTotalInr", "refundAmount", "customerRefundDue");

    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());

    /** Every money field set, so one the redaction forgets (a field added later) shows up. */
    private static <T> T withEveryAmount(T dto) throws IllegalAccessException {
        for (Field f : dto.getClass().getDeclaredFields()) {
            f.setAccessible(true);
            if (f.getType() == BigDecimal.class) f.set(dto, BigDecimal.TEN);
            if (f.getType() == Map.class && f.getName().equals("charges")) f.set(dto, Map.of("basic", BigDecimal.TEN));
        }
        return dto;
    }

    private static Set<String> amountsIn(Object dto) {
        Set<String> found = new TreeSet<>();
        collect(JSON.valueToTree(dto), found);
        return found;
    }

    private static void collect(JsonNode node, Set<String> found) {
        node.fields().forEachRemaining(e -> {
            if (e.getValue().isNumber() || e.getKey().equals("charges") && !e.getValue().isNull()) found.add(e.getKey());
            collect(e.getValue(), found);
        });
        if (node.isArray()) node.forEach(n -> collect(n, found));
    }

    @Test
    void aBookingAndItsVouchersKeepOnlyWhatTheClientPays() throws IllegalAccessException {
        BookingDocumentResponse d = withEveryAmount(new BookingDocumentResponse());
        d.setHasFile(true);
        d.setFileName("supplier-invoice.pdf");
        d.setPaymentBank("HDFC");
        d.setPurchaseCurrency("AED");
        d.setReferenceNumber("ABC123");
        d.setReissueHistory(List.of(new com.voyra.crm.dto.TicketVersion(null, "U1", "Dana", null, List.of(), List.of(), "OLD1", "V1",
                BigDecimal.TEN, "AED", BigDecimal.TEN, BigDecimal.TEN)));
        BookingDocumentResponse plain = withEveryAmount(new BookingDocumentResponse());
        BookingResponse b = withEveryAmount(new BookingResponse());
        b.setLowMargin(true);
        b.setPurchaseCurrency("AED");
        b.setDocuments(List.of(d, plain));

        BookingResponse seen = BookingViewOnly.redact(b);

        assertThat(seen.getViewOnly()).isTrue();
        assertThat(CLIENT_MONEY).containsAll(amountsIn(seen));
        assertThat(seen.getSellingPrice()).isEqualByComparingTo("10");
        assertThat(seen.getLowMargin()).isNull();
        assertThat(seen.getPurchaseCurrency()).isNull();
        BookingDocumentResponse voucher = seen.getDocuments().get(0);
        assertThat(voucher.isHasFile()).isFalse();
        assertThat(voucher.getFileName()).isNull();
        assertThat(voucher.getPaymentBank()).isNull();
        assertThat(voucher.getReferenceNumber()).isEqualTo("ABC123");
        assertThat(voucher.getSellingPrice()).isEqualByComparingTo("10");
        // the ticket before a reissue keeps its fare to the client and loses its cost, like the ticket itself
        assertThat(voucher.getReissueHistory()).singleElement().satisfies(v -> {
            assertThat(v.referenceNumber()).isEqualTo("OLD1");
            assertThat(v.sellingPrice()).isEqualByComparingTo("10");
            assertThat(v.purchasePrice()).isNull();
            assertThat(v.purchaseCurrency()).isNull();
            assertThat(v.netCost()).isNull();
        });
        assertThat(seen.getDocuments().get(1).getReissueHistory()).isNull();
    }

    /** What was invoiced or refunded after a cancellation is the price less the hidden charges, so none of it may show. */
    @Test
    void aCancelledBookingKeepsOnlyItsPrice() throws IllegalAccessException {
        BookingResponse b = withEveryAmount(new BookingResponse());
        b.setBookingStatus(com.voyra.crm.enums.BookingStatus.CANCELLED);
        b.setDocuments(List.of());

        assertThat(amountsIn(BookingViewOnly.redact(b))).containsExactlyInAnyOrder("sellingPrice", "sellingRate", "uninvoicedPrice");
    }

    @Test
    void aCancellationShowsNoAmountOrActivityWithAmounts() throws IllegalAccessException {
        CancellationDetailResponse d = CancellationDetailResponse.builder().row(withEveryAmount(new CancellationRowResponse()))
                .voyraRequests(new ArrayList<>()).followUps(List.of())
                .activity(List.of(activity("TICKET_REISSUED"), activity("PASSENGERS_CANCELLED"), activity("CANCELLATION_SCHEDULED"))).build();

        CancellationDetailResponse seen = BookingViewOnly.redact(d);

        assertThat(seen.getRow().getViewOnly()).isTrue();
        assertThat(amountsIn(seen.getRow())).isEmpty();
        assertThat(seen.getVoyraRequests()).isEmpty();
        assertThat(seen.getActivity()).extracting(BookingActivityResponse::getKind).containsExactly("CANCELLATION_SCHEDULED");
    }

    private static BookingActivityResponse activity(String kind) {
        return BookingActivityResponse.builder().kind(kind).build();
    }
}
