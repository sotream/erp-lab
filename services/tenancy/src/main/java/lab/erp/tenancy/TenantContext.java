package lab.erp.tenancy;

import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;

/**
 * The tenant of the work running on this thread (ADR 0024). Set by {@link TenantFilter} for a request and by
 * {@link #runAs} for a message or a job. It does not cross threads: new threads, {@code @Async} and schedulers start
 * with no tenant, which means no rows (fail closed), never another tenant's rows.
 */
public final class TenantContext {

    /** Same shape the gateway accepts: a lowercase slug, at most 63 characters. */
    private static final Pattern VALID = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    public static boolean isValid(Object tenant) {
        return tenant instanceof String s && VALID.matcher(s).matches();
    }

    public static Optional<String> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /** Runs the task as the tenant and restores the previous one, also when the task throws. */
    public static <T> T call(String tenant, Callable<T> task) throws Exception {
        if (!isValid(tenant)) throw new IllegalArgumentException("invalid tenant id");
        String previous = CURRENT.get();
        CURRENT.set(tenant);
        try {
            return task.call();
        } finally {
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
        }
    }

    public static void runAs(String tenant, Runnable task) {
        try {
            call(tenant, () -> {
                task.run();
                return null;
            });
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e); // unreachable: Runnable throws only unchecked
        }
    }

    private TenantContext() {}
}
