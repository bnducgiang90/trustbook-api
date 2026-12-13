package org.klkt.klktaccouting;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = {"trustbook.service-mail=false", "trustbook.provisioning-initial-ms=3600000",
        "trustbook.ops-digest-initial-ms=3600000"})
@MockBean({HikariDataSource.class, IDatabaseExecutor.class})
class RouteContractTests {
    @Autowired @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Test void preservesEveryMethodPathAndActionSelector() throws Exception {
        var expected = new ClassPathResource("http-63ff61a.txt").getContentAsString(StandardCharsets.UTF_8)
                .lines().toList();
        var actual = new ArrayList<String>();
        mappings.getHandlerMethods().forEach((route,handler) -> {
            if (!handler.getBeanType().getName().startsWith("org.klkt.klktaccouting.")) return;
            var conditions = route.getParamsCondition().getExpressions();
            String suffix = conditions.isEmpty() ? "" : "?" + String.join("&",conditions.stream()
                    .map(Object::toString).sorted().toList());
            for (var verb : route.getMethodsCondition().getMethods()) {
                for (var path : route.getPatternValues()) actual.add(verb.name()+" "+path+suffix);
            }
        });
        Collections.sort(actual);
        assertEquals(expected,actual);
    }
}
