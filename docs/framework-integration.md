# Framework Integration

## Quarkus

Add `forwardmeasure-jpa-quarkus`, the PostgreSQL JDBC extension, and the
identity/model modules. Configure the application:

```properties
quarkus.datasource.db-kind=postgresql
quarkus.hibernate-orm.multitenant=SCHEMA
quarkus.hibernate-orm.schema-management.strategy=none
quarkus.hibernate-orm.mapping.format.global=ignore
quarkus.hibernate-orm.packages=com.forwardmeasure.jpa.identity.entity,com.forwardmeasure.jpa.locking.entity,com.forwardmeasure.jpa.asynctask.entity,com.forwardmeasure.jpa.asynctask.converter,com.example.domain.entity
```

The format setting explicitly permits Hibernate JSON columns to use the
application's standard mapper when the application has not installed custom
JSON serialization behavior. An application with customized serialization
must instead provide the Quarkus persistence-unit `FormatMapper` described by
Quarkus; it must not silently reuse REST-specific customization for stored
data.

Liquibase remains deployment-owned. Bind `TenantScope` before beginning the
Quarkus transaction.

Application repositories extend `AbstractBaseRepository`,
`AbstractAuditedEntityRepository`, or `AbstractOwnedEntityRepository` and are
standard-JPA classes shared across hosts. Application code injects services,
not repositories. Shared services use `jakarta.transaction.Transactional`;
`SystemLockService.acquireLock` requires an existing transaction.

## Spring Boot

Adding `forwardmeasure-jpa-spring` activates
`ForwardMeasureJpaAutoConfiguration`. It supplies defaults only when the
application has not supplied its own tenant scope, resolver, connection
provider, shared repository, or service.

Scan shared and application entities and disable ORM schema generation:

```properties
spring.jpa.hibernate.ddl-auto=none
spring.jpa.open-in-view=false
```

The auto-configuration exposes the same `ActorRepository`, `ActorService`,
`SystemLockRepository`, `SystemLockService`, and optional async-task beans used
by the other hosts. There are no Spring Data domain-repository variants.
Controllers and messaging endpoints depend on domain services. Lock
acquisition uses mandatory Jakarta Transaction propagation and must occur
within the business transaction that the lock protects.

## Micronaut

Adding `forwardmeasure-jpa-micronaut` installs the tenant scope, Hibernate
services, and repository defaults. Micronaut performs entity discovery at
compile time. The adapter generates metadata for the shared identity model;
the consuming application generates metadata for its own JPA entities:

```java
@Introspected(
    packages = "com.example.domain",
    includedAnnotations = Entity.class)
final class ApplicationEntityIntrospection {
}
```

Configure entity scanning and disable schema generation:

```yaml
jpa:
  default:
    entity-scan:
      packages:
        - com.forwardmeasure.jpa.identity.entity
        - com.forwardmeasure.jpa.locking.entity
        - com.forwardmeasure.jpa.asynctask.entity
        - com.example.domain.entity
    properties:
      hibernate:
        hbm2ddl:
          auto: none
```

Micronaut registers the same common standard-JPA repositories and Jakarta
Transaction services. There are no Micronaut Data domain-repository variants.
Micronaut generates AOP at compile time and therefore cannot add transaction
interception to a precompiled portable service returned by a factory. The
adapter applies the Jakarta Transaction metadata through one generic service
proxy; it does not introduce Micronaut-specific domain implementations. Native
proxy metadata for the shared service interfaces is packaged with the adapter.
A binding hands the proxy its `BeanLocator`, and the proxy finds the host's
Hibernate transaction manager itself, so no binding handles a Hibernate type:

```java
@Singleton
OrderService orderService(JpaRepositoryContext context, BeanLocator beans) {
  return MicronautTransactionalServiceProxy.create(
      OrderService.class, OrderServices.create(context).orders(), beans);
}
```

`create(type, service, beans, "<name>")` uses a named unit's transaction
manager instead. There is no overload that takes a transaction manager: every
binding, and this adapter's own common services, pass the bean locator.

Direct repository work requires an active transaction; application entry
points normally use the service boundary. Lock acquisition requires an
existing transaction.

## Named Persistence Units Outside Tenant Routing

Every adapter routes its default persistence unit to the tenants' databases.
An application whose data lives once for the whole deployment, in its own
schema of the control-plane database (AgentOS billing in `agent_os_billing`,
for example), declares a named persistence unit beside the default one. The
adapter never routes a named unit to a tenant, hands its entity manager to
repositories as a qualified `JpaRepositoryContext`, and leaves its
transactions to the framework. The default unit, its unqualified repository
context, and its transactions stay exactly as they are; an unqualified
injection point never receives a named unit's beans. Liquibase still owns the
unit's schema, and schema generation stays off.

The unit's repositories are made over the qualified context, in a repository
package, as every other repository is. Its services carry Jakarta
`@Transactional`. A service of a named unit that must never join a tenant's
transaction declares `REQUIRES_NEW`.

| | Declared by | Repository context | Transactions |
| --- | --- | --- | --- |
| Quarkus | `quarkus.hibernate-orm.<name>` | `@NamedPersistenceUnit("<name>") JpaRepositoryContext` | Narayana; `@Transactional` through the usual CDI interception |
| Spring Boot | `forwardmeasure.jpa.persistence-units.<name>` | `@Qualifier("<name>") JpaRepositoryContext` | `@Qualifier("<name>") PlatformTransactionManager`, applied by `SpringTransactionalServiceProxy` |
| Micronaut | `jpa.<name>` over `datasources.<name>`, plus `forwardmeasure.jpa.persistence-units.<name>` | `@Named("<name>") JpaRepositoryContext` | Micronaut's transaction manager for `<name>`, which `MicronautTransactionalServiceProxy.create(type, service, beans, "<name>")` finds itself |

A unit may not be named `default`; that is the tenant unit.

### Quarkus

Quarkus builds the unit. This adapter's tenant resolver and tenant connection
resolver are persistence-unit extensions of the default unit only, and a named
unit keeps Quarkus's default of no multitenancy, so nothing else is declared:

```yaml
quarkus:
  hibernate-orm:
    billing:
      datasource: <default>
      packages: com.example.billing.entity
      schema-management:
        strategy: none
```

```java
@Produces
@ApplicationScoped
BillingStoreImpl billingStore(
    InterceptionProxy<BillingStoreImpl> interception,
    @NamedPersistenceUnit("billing") JpaRepositoryContext billing) {
  return interception.create(new BillingStoreImpl(BillingServices.create(billing)));
}
```

Only the default unit may list the application's tenant entities, and a named
unit only its own.

### Spring Boot

Spring Boot builds one unit, so this adapter builds each declared named unit
over the application's `DataSource` (the control-plane database), with the
declared packages' entities only:

```yaml
forwardmeasure:
  jpa:
    persistence-units:
      billing:
        packages:
          - com.example.billing.entity
        # Optional further Hibernate properties for this unit only.
        properties:
          hibernate.jdbc.batch_size: "50"
```

It registers `billingEntityManagerFactory` (a
`LocalContainerEntityManagerFactoryBean` with Hibernate as the vendor and
`hibernate.hbm2ddl.auto=none` unless `properties` say otherwise),
`billingTransactionManager` (a `JpaTransactionManager`), and
`billingRepositoryContext`. Each is qualified `@Qualifier("billing")` and none
is a default candidate, so Boot still creates its own tenant unit and
transaction manager, and every unqualified injection point still receives
them. Boot's `spring.jpa.*` settings and `HibernatePropertiesCustomizer`s,
the tenant routing among them, apply to Boot's unit only. Boot's entity scan
must not include a named unit's packages.

Spring's `@Transactional` support always uses the default transaction
manager, and Jakarta's annotation names none, so a named unit's service is
exposed through its interface only, proxied with the unit's transaction
manager:

```java
@Bean
BillingStore billingStore(
    @Qualifier("billing") JpaRepositoryContext billing,
    @Qualifier("billing") PlatformTransactionManager billingTransactions) {
  return SpringTransactionalServiceProxy.create(
      BillingStore.class,
      new BillingStoreImpl(BillingServices.create(billing)),
      billingTransactions);
}
```

`enabled: false` leaves a declared unit unbuilt.

### Micronaut

Micronaut builds the unit from `jpa.<name>` over `datasources.<name>`, with its
own transaction manager. The declaration under `forwardmeasure.jpa` tells this
adapter to keep the tenant routing off it (its service-registry configurer
routes every other unit) and to produce its repository context:

```yaml
datasources:
  billing:
    url: ${datasources.default.url}
    username: ${datasources.default.username}
    password: ${datasources.default.password}
    driver-class-name: org.postgresql.Driver
jpa:
  billing:
    entity-scan:
      enabled: true
      packages:
        - com.example.billing.entity
    properties:
      hibernate:
        hbm2ddl:
          auto: none
forwardmeasure:
  jpa:
    persistence-units:
      billing:
        enabled: true
```

```java
@Singleton
BillingStore billingStore(@Named("billing") JpaRepositoryContext billing, BeanLocator beans) {
  return MicronautTransactionalServiceProxy.create(
      BillingStore.class,
      new BillingStoreImpl(BillingServices.create(billing)),
      beans,
      "billing");
}
```

The named context is a secondary bean of the lowest precedence, so an
unqualified `JpaRepositoryContext` is still the default unit's, or the
application's own. No application replaces this adapter's beans to keep a unit
off the tenant routing.

## Named Locks

An application that uses `SystemLockService` includes this changelog from its
deployment-owned migration root:

```xml
<include file="db/changelog/forwardmeasure-jpa-locking.xml" />
```

It then owns explicit, reviewable changesets that seed each supported
`system_lock.lock_name`. Runtime code never creates an absent lock implicitly.
