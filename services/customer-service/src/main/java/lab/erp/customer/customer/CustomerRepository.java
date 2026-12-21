package lab.erp.customer.customer;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    /** {@code pattern} is already escaped with ! for LIKE. */
    @Query("""
            select c from Customer c where lower(c.firstName) like lower(:pattern) escape '!'
               or lower(c.lastName) like lower(:pattern) escape '!'
               or lower(c.companyName) like lower(:pattern) escape '!'
               or lower(c.email) like lower(:pattern) escape '!'
               or lower(c.registrationNumber) like lower(:pattern) escape '!'""")
    Page<Customer> search(String pattern, Pageable pageable);
}
