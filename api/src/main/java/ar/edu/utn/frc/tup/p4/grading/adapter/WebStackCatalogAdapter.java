package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.port.ComponentStackCatalog;
import ar.edu.utn.frc.tup.p4.grading.usecase.WebStackCatalog;
import org.springframework.stereotype.Component;

/**
 * Answers the stack ids of the embedded web stack contract to the execution admission.
 */
@Component
public final class WebStackCatalogAdapter implements ComponentStackCatalog {

    @Override
    public boolean isKnown(final String stackId) {
        return WebStackCatalog.contract().find(stackId).isPresent();
    }
}
