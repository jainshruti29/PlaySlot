package com.playslot.architecture;

import java.util.List;
import java.util.stream.Stream;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

class ModuleBoundariesTest {

    private static final String BASE = "com.playslot";
    private static final String SHARED_API = BASE + ".shared.api..";
    private static final List<String> FEATURES = List.of(
        "identity", "venue", "catalog", "search", "availability", "pricing", "booking",
        "payment", "notification", "administration"
    );
    private static final List<String> LAYERS = List.of("api", "application", "domain", "infrastructure");
    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
        .withImportOption(new ImportOption.DoNotIncludeTests())
        .importPackages(BASE);

    @Test
    void productionClassesBelongToAFeatureLayerOrBootstrap() {
        String[] featureLayers = featurePackages()
            .flatMap(feature -> LAYERS.stream().map(layer -> feature + "." + layer + ".."))
            .toArray(String[]::new);

        classes().that().doNotHaveSimpleName("package-info")
            .should().resideInAnyPackage(featureLayers)
            .orShould().resideInAPackage(BASE + ".config..")
            .orShould().resideInAPackage(SHARED_API)
            .orShould().haveFullyQualifiedName(BASE + ".PlaySlotApplication")
            .check(PRODUCTION_CLASSES);
    }

    @Test
    void sharedApiIsIndependentOfFeaturesAndBootstrap() {
        noClasses().that().resideInAPackage(SHARED_API)
            .should().dependOnClassesThat(resideInAnyPackage(BASE + "..")
                .and(not(resideInAnyPackage(SHARED_API))))
            .check(PRODUCTION_CLASSES);
    }

    @ParameterizedTest(name = "{0} respects module and layer boundaries")
    @MethodSource("featurePackages")
    void featuresRespectModuleAndLayerBoundaries(String feature) {
        String api = feature + ".api..";
        String application = feature + ".application..";
        String domain = feature + ".domain..";
        String infrastructure = feature + ".infrastructure..";
        String inbound = feature + ".application.port.in..";
        String events = feature + ".application.event..";
        String[] otherFeatures = featurePackages()
            .filter(other -> !other.equals(feature))
            .map(other -> other + "..")
            .toArray(String[]::new);
        String[] publishedContracts = featurePackages()
            .flatMap(other -> Stream.of(other + ".application.port.in..", other + ".application.event.."))
            .toArray(String[]::new);

        noClasses().that().resideInAPackage(feature + "..")
            .should().dependOnClassesThat(resideInAnyPackage(otherFeatures)
                .and(not(resideInAnyPackage(publishedContracts))))
            .because("other features expose only inbound application ports and events")
            .allowEmptyShould(true)
            .check(PRODUCTION_CLASSES);

        noClasses().that().resideInAPackage(feature + "..")
            .should().dependOnClassesThat().resideInAnyPackage(BASE, BASE + ".config..")
            .because("the composition root wires features and features cannot call back into it")
            .allowEmptyShould(true)
            .check(PRODUCTION_CLASSES);

        noClasses().that().resideInAPackage(api)
            .should().dependOnClassesThat(resideInAnyPackage(BASE + "..")
                .and(not(resideInAnyPackage(api, inbound, SHARED_API))))
            .because("HTTP adapters use shared HTTP contracts and their own feature's inbound application ports")
            .allowEmptyShould(true)
            .check(PRODUCTION_CLASSES);

        noClasses().that().resideInAPackage(application)
            .should().dependOnClassesThat().resideInAnyPackage(api, infrastructure, SHARED_API)
            .because("application use cases depend on ports rather than adapters")
            .allowEmptyShould(true)
            .check(PRODUCTION_CLASSES);

        noClasses().that().resideInAPackage(infrastructure)
            .should().dependOnClassesThat().resideInAnyPackage(api, SHARED_API)
            .because("outbound and event adapters do not depend on HTTP adapters")
            .allowEmptyShould(true)
            .check(PRODUCTION_CLASSES);

        classes().that().resideInAPackage(domain)
            .should().onlyDependOnClassesThat().resideInAnyPackage("java..", domain)
            .because("domain behavior uses only the JDK and its own domain types")
            .allowEmptyShould(true)
            .check(PRODUCTION_CLASSES);

        classes().that().resideInAnyPackage(inbound, events)
            .should().onlyDependOnClassesThat().resideInAnyPackage("java..", inbound, events)
            .because("published contracts do not expose internal types or foreign contracts")
            .allowEmptyShould(true)
            .check(PRODUCTION_CLASSES);
    }

    private static Stream<String> featurePackages() {
        return FEATURES.stream().map(feature -> BASE + "." + feature);
    }
}
