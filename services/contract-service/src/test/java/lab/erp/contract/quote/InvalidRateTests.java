package lab.erp.contract.quote;

import static org.assertj.core.api.Assertions.assertThat;

import lab.erp.contract.config.ContractsProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class InvalidRateTests {

    @ParameterizedTest
    @ValueSource(strings = {"-0.01", "1.0", "0.05905"})
    void invalidRate(String rate) {
        new ApplicationContextRunner()
                .withUserConfiguration(Props.class)
                .withPropertyValues("erp.contracts.annual-rate=" + rate)
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @EnableConfigurationProperties(ContractsProperties.class)
    static class Props {}
}
