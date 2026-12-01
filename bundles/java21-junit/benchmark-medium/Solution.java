package solution;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Modelo de negocio representativo de un ejercicio de programación de TUP:
 * Gestión de pedidos con líneas de ítem, cálculo de subtotales, descuentos e impuestos.
 */
public final class Solution {

    public record Item(String sku, String name, BigDecimal unitPrice, int quantity) {
        public Item {
            Objects.requireNonNull(sku, "sku must not be null");
            Objects.requireNonNull(name, "name must not be null");
            Objects.requireNonNull(unitPrice, "unitPrice must not be null");
            if (unitPrice.compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("unitPrice must be >= 0");
            }
            if (quantity <= 0) {
                throw new IllegalArgumentException("quantity must be > 0");
            }
        }

        public BigDecimal subtotal() {
            return unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
        }
    }

    public enum CustomerTier {
        STANDARD(BigDecimal.ZERO),
        SILVER(new BigDecimal("0.05")),
        GOLD(new BigDecimal("0.10")),
        PLATINUM(new BigDecimal("0.15"));

        private final BigDecimal discountRate;

        CustomerTier(BigDecimal discountRate) {
            this.discountRate = discountRate;
        }

        public BigDecimal discountRate() {
            return discountRate;
        }
    }

    public record OrderSummary(
            BigDecimal rawTotal,
            BigDecimal discountAmount,
            BigDecimal taxableAmount,
            BigDecimal taxAmount,
            BigDecimal finalTotal
    ) {}

    private final List<Item> items = new ArrayList<>();
    private final CustomerTier tier;
    private final BigDecimal taxRate;

    public Solution(CustomerTier tier, BigDecimal taxRate) {
        this.tier = Objects.requireNonNull(tier, "tier must not be null");
        this.taxRate = Objects.requireNonNull(taxRate, "taxRate must not be null");
    }

    public void addItem(Item item) {
        items.add(Objects.requireNonNull(item, "item must not be null"));
    }

    public List<Item> getItems() {
        return Collections.unmodifiableList(items);
    }

    public OrderSummary calculateSummary() {
        BigDecimal rawTotal = items.stream()
                .map(Item::subtotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        BigDecimal discountAmount = rawTotal.multiply(tier.discountRate()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxableAmount = rawTotal.subtract(discountAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxAmount = taxableAmount.multiply(taxRate).setScale(2, RoundingMode.HALF_UP);
        BigDecimal finalTotal = taxableAmount.add(taxAmount).setScale(2, RoundingMode.HALF_UP);

        return new OrderSummary(rawTotal, discountAmount, taxableAmount, taxAmount, finalTotal);
    }
}
