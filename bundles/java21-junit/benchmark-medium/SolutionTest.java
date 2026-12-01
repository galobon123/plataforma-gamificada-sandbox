package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import solution.Solution;
import solution.Solution.CustomerTier;
import solution.Solution.Item;
import solution.Solution.OrderSummary;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DisplayName("Pruebas del cálculo de pedidos y descuentos")
final class SolutionTest {

    private static final BigDecimal IVA_21 = new BigDecimal("0.21");

    @Test
    @DisplayName("Un pedido sin ítems debe totalizar cero")
    void emptyOrderProducesZeroTotal() {
        Solution order = new Solution(CustomerTier.STANDARD, IVA_21);
        OrderSummary summary = order.calculateSummary();

        assertNotNull(summary);
        assertEquals(new BigDecimal("0.00"), summary.rawTotal());
        assertEquals(new BigDecimal("0.00"), summary.discountAmount());
        assertEquals(new BigDecimal("0.00"), summary.finalTotal());
    }

    @ParameterizedTest
    @CsvSource({
            "STANDARD, 100.00, 0.00, 100.00, 21.00, 121.00",
            "SILVER,   100.00, 5.00,  95.00,  19.95, 114.95",
            "GOLD,     100.00, 10.00, 90.00,  18.90, 108.90",
            "PLATINUM, 100.00, 15.00, 85.00,  17.85, 102.85"
    })
    @DisplayName("Cálculo de descuentos según categoría de cliente")
    void calculatesDiscountsByTier(
            CustomerTier tier,
            String raw,
            String discount,
            String taxable,
            String tax,
            String total
    ) {
        Solution order = new Solution(tier, IVA_21);
        order.addItem(new Item("SKU-1", "Producto A", new BigDecimal(raw), 1));

        OrderSummary summary = order.calculateSummary();
        assertEquals(new BigDecimal(raw), summary.rawTotal());
        assertEquals(new BigDecimal(discount), summary.discountAmount());
        assertEquals(new BigDecimal(taxable), summary.taxableAmount());
        assertEquals(new BigDecimal(tax), summary.taxAmount());
        assertEquals(new BigDecimal(total), summary.finalTotal());
    }

    @Test
    @DisplayName("Múltiples ítems con cantidades diversas")
    void multipleItemsCalculatedCorrectly() {
        Solution order = new Solution(CustomerTier.GOLD, IVA_21);
        order.addItem(new Item("SKU-1", "Mouse", new BigDecimal("25.50"), 2)); // 51.00
        order.addItem(new Item("SKU-2", "Teclado", new BigDecimal("75.00"), 1)); // 75.00
        order.addItem(new Item("SKU-3", "Cable USB", new BigDecimal("10.00"), 3)); // 30.00
        // Total bruto: 156.00. Descuento GOLD (10%): 15.60. Base: 140.40. IVA (21%): 29.48. Total: 169.88.

        OrderSummary summary = order.calculateSummary();
        assertEquals(new BigDecimal("156.00"), summary.rawTotal());
        assertEquals(new BigDecimal("15.60"), summary.discountAmount());
        assertEquals(new BigDecimal("140.40"), summary.taxableAmount());
        assertEquals(new BigDecimal("29.48"), summary.taxAmount());
        assertEquals(new BigDecimal("169.88"), summary.finalTotal());
    }

    @Nested
    @DisplayName("Validaciones de invariantes de negocio")
    class Validations {

        @Test
        @DisplayName("Rechaza precio unitario negativo")
        void negativePriceRejected() {
            assertThrows(IllegalArgumentException.class, () ->
                    new Item("SKU-X", "Invalido", new BigDecimal("-1.00"), 1)
            );
        }

        @Test
        @DisplayName("Rechaza cantidad menor o igual a cero")
        void zeroOrNegativeQuantityRejected() {
            assertThrows(IllegalArgumentException.class, () ->
                    new Item("SKU-X", "Invalido", new BigDecimal("10.00"), 0)
            );
            assertThrows(IllegalArgumentException.class, () ->
                    new Item("SKU-X", "Invalido", new BigDecimal("10.00"), -5)
            );
        }

        @Test
        @DisplayName("Rechaza campos nulos en Item")
        void nullFieldsRejected() {
            assertThrows(NullPointerException.class, () ->
                    new Item(null, "Item", new BigDecimal("10.00"), 1)
            );
            assertThrows(NullPointerException.class, () ->
                    new Item("SKU-X", null, new BigDecimal("10.00"), 1)
            );
            assertThrows(NullPointerException.class, () ->
                    new Item("SKU-X", "Item", null, 1)
            );
        }
    }
}
