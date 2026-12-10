package com.playslot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.playslot.administration.application.port.in.ReadActivityReport;
import com.playslot.administration.application.port.in.SupportCases;
import com.playslot.booking.application.port.in.CustomerCheckout;
import com.playslot.booking.application.port.in.ReadBookings;
import com.playslot.booking.application.port.in.ReadOwnerCalendar;
import com.playslot.pricing.application.port.in.PricingRules;
import com.playslot.search.application.port.in.NearbyVenues;
import com.playslot.shared.api.CursorPage;
import com.playslot.shared.api.CursorPageRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiContractTest {
    static final String BASE = "/api/v1";
    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete", "head", "options");

    @Test
    void documentsExactlyTheVersionedControllerOperationsIncludingConditionalControllers() throws Exception {
        var doc = specification();
        var paths = object(doc.get("paths"));
        var documented = new TreeSet<String>();
        var operationIds = new HashSet<Object>();
        var mapping = new RequestMappingHandlerMapping() {
            Set<String> operations(Class<?> controller) {
                var routes = new TreeSet<String>();
                for (var method : controller.getDeclaredMethods()) {
                    var info = getMappingForMethod(method, controller);
                    if (info == null) continue;
                    assertThat(info.getMethodsCondition().getMethods()).as(method.toString()).isNotEmpty();
                    for (String route : info.getPatternValues()) {
                        if (route.startsWith(BASE + "/")) {
                            info.getMethodsCondition().getMethods().forEach(verb -> routes.add(verb + " "
                                + normalize(route.substring(BASE.length()))));
                        }
                    }
                }
                return routes;
            }
        };
        var implemented = new TreeSet<String>();
        var resolver = new PathMatchingResourcePatternResolver();
        for (var resource : resolver.getResources("classpath*:com/playslot/**/api/*Controller.class")) {
            String url = resource.getURL().toString();
            String name = url.substring(url.lastIndexOf("/com/playslot/") + 1, url.length() - ".class".length())
                .replace('/', '.');
            var controller = Class.forName(name);
            if (controller.isAnnotationPresent(RestController.class)) implemented.addAll(mapping.operations(controller));
        }
        for (var path : paths.entrySet()) {
            var item = object(path.getValue());
            for (var entry : item.entrySet()) {
                if (!METHODS.contains(entry.getKey())) continue;
                String route = entry.getKey().toUpperCase(Locale.ROOT) + " " + normalize(path.getKey());
                var operation = object(entry.getValue());
                assertThat(documented.add(route)).as(route).isTrue();
                assertThat(operation.get("operationId")).as(route).isInstanceOf(String.class);
                assertThat(operationIds.add(operation.get("operationId"))).as(route).isTrue();
                assertThat(object(operation.get("responses")).keySet()).as(route).anyMatch(code -> code.startsWith("2"));
            }
        }
        assertThat(implemented).isNotEmpty().containsExactlyElementsOf(documented);
        verifyReferences(doc, doc);
    }

    @Test
    void documentsCursorPaginationDefaultsAndBounds() throws IOException, NoSuchFieldException {
        var parameters = object(object(specification().get("components")).get("parameters"));
        var limit = object(object(parameters.get("PageSize")).get("schema"));
        var limitField = CursorPageRequest.class.getDeclaredField("limit");
        assertThat(limit).containsEntry("default", new CursorPageRequest(null, null).limit())
            .containsEntry("minimum", Math.toIntExact(limitField.getAnnotation(Min.class).value()))
            .containsEntry("maximum", Math.toIntExact(limitField.getAnnotation(Max.class).value()));
        var cursor = object(object(parameters.get("Cursor")).get("schema"));
        var size = CursorPageRequest.class.getDeclaredField("cursor").getAnnotation(Size.class);
        assertThat(cursor).containsEntry("minLength", size.min()).containsEntry("maxLength", size.max());
    }

    @Test
    void responsePropertiesMatchImplementedRecords() throws IOException {
        var schemas = object(object(specification().get("components")).get("schemas"));
        var records = Map.ofEntries(
            Map.entry("DiscoveryVenue", NearbyVenues.Venue.class),
            Map.entry("RateRevision", PricingRules.Revision.class),
            Map.entry("RateValues", PricingRules.Rates.class),
            Map.entry("SupportCase", SupportCases.Case.class),
            Map.entry("SupportCasePage", SupportCases.Page.class),
            Map.entry("SupportHistoryEntry", SupportCases.Entry.class),
            Map.entry("ActivityCourt", ReadActivityReport.Court.class),
            Map.entry("ActivityReport", ReadActivityReport.Report.class),
            Map.entry("ActivityTotals", ReadActivityReport.Totals.class),
            Map.entry("Booking", ReadBookings.Booking.class),
            Map.entry("BookingPage", CursorPage.class),
            Map.entry("Quote", CustomerCheckout.Quote.class),
            Map.entry("OwnerCalendar", ReadOwnerCalendar.Calendar.class)
        );
        records.forEach((schema, type) -> {
            var expected = Arrays.stream(type.getRecordComponents()).map(component -> component.getName())
                .collect(Collectors.toSet());
            assertThat(object(object(schemas.get(schema)).get("properties")).keySet()).as(schema)
                .containsExactlyInAnyOrderElementsOf(expected);
        });
    }

    static Map<String, Object> specification() throws IOException {
        var file = Path.of(System.getProperty("playslot.openapi",
            "../docs/architecture/lld/openapi.yaml"));
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (var reader = Files.newBufferedReader(file)) {
            return object(new Yaml(new SafeConstructor(options)).load(reader));
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }

    private static String normalize(String route) {
        return route.replaceAll("\\{[^}]+}", "{}");
    }

    private static void verifyReferences(Object node, Map<String, Object> doc) {
        if (node instanceof Map<?, ?> fields) {
            if (fields.get("$ref") instanceof String ref && ref.startsWith("#/")) {
                Object target = doc;
                for (String key : ref.substring(2).split("/")) {
                    target = object(target).get(key.replace("~1", "/").replace("~0", "~"));
                    assertThat(target).as("OpenAPI reference %s", ref).isNotNull();
                }
            }
            fields.values().forEach(value -> verifyReferences(value, doc));
        } else if (node instanceof Iterable<?> values) {
            values.forEach(value -> verifyReferences(value, doc));
        }
    }
}
