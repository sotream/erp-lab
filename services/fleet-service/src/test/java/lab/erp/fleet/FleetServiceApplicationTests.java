package lab.erp.fleet;

import static org.assertj.core.api.Assertions.assertThat;

import lab.erp.fleet.security.TestJwt;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
@Import({TestcontainersConfiguration.class, TestJwt.Config.class})
class FleetServiceApplicationTests {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void contextLoads() {
        Integer n = jdbc.queryForObject(
                "select count(*) from information_schema.tables where table_name = 'vehicle'", Integer.class);
        assertThat(n).isEqualTo(1);
    }
}
