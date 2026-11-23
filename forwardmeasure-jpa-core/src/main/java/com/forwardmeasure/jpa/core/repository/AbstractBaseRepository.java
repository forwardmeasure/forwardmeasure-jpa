/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.jpa.core.repository;

import com.forwardmeasure.jpa.core.entity.AbstractBaseEntity;
import com.forwardmeasure.jpa.core.query.InvalidKeysetCursorException;
import com.forwardmeasure.jpa.core.query.JpaSpecification;
import com.forwardmeasure.jpa.core.query.KeysetPage;
import com.forwardmeasure.jpa.core.query.KeysetPageRequest;
import com.forwardmeasure.jpa.core.query.KeysetValues;
import com.forwardmeasure.jpa.core.query.Page;
import com.forwardmeasure.jpa.core.query.PageRequest;
import com.forwardmeasure.jpa.core.query.QuerySlice;
import com.forwardmeasure.jpa.core.query.SortDirection;
import com.forwardmeasure.jpa.core.query.SortOrder;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.ManagedType;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/** Standard-JPA repository base shared by every supported application host. */
public abstract class AbstractBaseRepository<
    T extends AbstractBaseEntity<I>, I extends Serializable> {

  @PersistenceContext EntityManager entityManager;

  private volatile Class<T> entityClass;

  protected final EntityManager entityManager() {
    if (entityManager == null) {
      throw new IllegalStateException(
          "No persistence context was injected into " + getClass().getName());
    }
    return entityManager;
  }

  /**
   * Connects a repository created by a framework factory to that framework's transaction-scoped
   * entity-manager proxy.
   *
   * <p>Application code never calls this method. Quarkus normally injects the {@link
   * PersistenceContext} field directly; Spring and Micronaut adapter configuration uses this hook
   * when it creates the same common repository class through a framework factory.
   */
  public final void bindPersistenceContext(EntityManager context) {
    EntityManager required = Objects.requireNonNull(context, "context");
    if (entityManager != null && entityManager != required) {
      throw new IllegalStateException(
          "Persistence context is already bound for " + getClass().getName());
    }
    entityManager = required;
  }

  @SuppressWarnings("unchecked")
  public final Class<T> entityClass() {
    Class<T> resolved = entityClass;
    if (resolved == null) {
      resolved = (Class<T>) RepositoryTypeResolver.resolveEntityClass(getClass());
      entityClass = resolved;
    }
    return resolved;
  }

  public void persist(T entity) {
    entityManager().persist(Objects.requireNonNull(entity, "entity"));
  }

  public void persistAndFlush(T entity) {
    persist(entity);
    flush();
  }

  public T merge(T entity) {
    return entityManager().merge(Objects.requireNonNull(entity, "entity"));
  }

  public void persist(Iterable<T> entities) {
    Objects.requireNonNull(entities, "entities").forEach(this::persist);
  }

  @SafeVarargs
  public final void persist(T first, T... remaining) {
    persist(first);
    Objects.requireNonNull(remaining, "remaining");
    for (T entity : remaining) {
      persist(entity);
    }
  }

  public void delete(T entity) {
    Objects.requireNonNull(entity, "entity");
    entityManager().remove(isPersistent(entity) ? entity : merge(entity));
  }

  public boolean deleteById(I id) {
    Optional<T> existing = findByIdOptional(id);
    existing.ifPresent(this::delete);
    return existing.isPresent();
  }

  public long deleteAll() {
    var builder = entityManager().getCriteriaBuilder();
    CriteriaDelete<T> delete = builder.createCriteriaDelete(entityClass());
    delete.from(entityClass());
    return entityManager().createQuery(delete).executeUpdate();
  }

  public boolean isPersistent(T entity) {
    return entityManager().contains(Objects.requireNonNull(entity, "entity"));
  }

  public T findById(I id) {
    return entityManager().find(entityClass(), requireId(id));
  }

  public T findById(I id, LockModeType lockMode) {
    return entityManager()
        .find(entityClass(), requireId(id), Objects.requireNonNull(lockMode, "lockMode"));
  }

  public Optional<T> findByIdOptional(I id) {
    return Optional.ofNullable(findById(id));
  }

  public Optional<T> findByIdOptional(I id, LockModeType lockMode) {
    return Optional.ofNullable(findById(id, lockMode));
  }

  public List<T> listAll() {
    CriteriaQuery<T> query = criteriaQuery();
    query.select(root(query));
    return List.copyOf(entityManager().createQuery(query).getResultList());
  }

  public Stream<T> streamAll() {
    CriteriaQuery<T> query = criteriaQuery();
    query.select(root(query));
    return entityManager().createQuery(query).getResultStream();
  }

  public Page<T> page(PageRequest request) {
    return page(request, null);
  }

  public Page<T> page(PageRequest request, JpaSpecification<T> specification) {
    Objects.requireNonNull(request, "request");
    var builder = entityManager().getCriteriaBuilder();

    CriteriaQuery<T> dataQuery = builder.createQuery(entityClass());
    Root<T> dataRoot = dataQuery.from(entityClass());
    dataQuery.select(dataRoot);
    if (specification != null) {
      dataQuery.where(specification.toPredicate(dataRoot, dataQuery, builder));
    }

    List<SortOrder> sort =
        request.sort().isEmpty()
            ? List.of(new SortOrder(identifierAttribute().getName(), SortDirection.ASCENDING))
            : request.sort();
    dataQuery.orderBy(
        sort.stream()
            .map(
                order ->
                    order.direction() == SortDirection.ASCENDING
                        ? builder.asc(resolvePath(dataRoot, order.property()))
                        : builder.desc(resolvePath(dataRoot, order.property())))
            .toList());

    List<T> items =
        List.copyOf(
            entityManager()
                .createQuery(dataQuery)
                .setFirstResult(request.offset())
                .setMaxResults(request.limit())
                .getResultList());

    CriteriaQuery<Long> countQuery = builder.createQuery(Long.class);
    Root<T> countRoot = countQuery.from(entityClass());
    if (specification != null) {
      countQuery.where(specification.toPredicate(countRoot, countQuery, builder));
    }
    countQuery.select(
        countQuery.isDistinct() ? builder.countDistinct(countRoot) : builder.count(countRoot));

    return new Page<>(
        items,
        entityManager().createQuery(countQuery).getSingleResult(),
        request.offset(),
        request.limit());
  }

  /** The first or a later page of every row, read by keys; see {@link KeysetPageRequest}. */
  public KeysetPage<T> keysetPage(KeysetPageRequest request) {
    return keysetPage(request, null);
  }

  /**
   * The rows the specification selects that sort after {@code request.after()}, {@code
   * request.limit()} at most, with the next page's key when more follow. One query, with the
   * Criteria API: it reads one row more than the limit to tell whether another page follows, and
   * never counts the list.
   *
   * @throws InvalidKeysetCursorException when {@code after} does not fit the sort: another number
   *     of values, or a value that is not of its attribute's type
   */
  public KeysetPage<T> keysetPage(KeysetPageRequest request, JpaSpecification<T> specification) {
    return keysetPage(request, specification, 0);
  }

  /**
   * Resume a previously issued offset cursor in the same ordered, filtered query. This page gives
   * the caller a key for its next request, even when its original cursor used a position.
   */
  public KeysetPage<T> keysetPage(
      KeysetPageRequest request, JpaSpecification<T> specification, int initialOffset) {
    Objects.requireNonNull(request, "request");
    if (initialOffset < 0
        || (initialOffset != 0 && (request.after() != null || request.afterRow() != null))) {
      throw new IllegalArgumentException(
          "A nonnegative initial offset may be used only before the first key");
    }
    var builder = entityManager().getCriteriaBuilder();
    List<SortOrder> sort = keysetSort(request.sort());

    CriteriaQuery<Tuple> query = builder.createTupleQuery();
    Root<T> root = query.from(entityClass());
    List<Path<?>> paths = new ArrayList<>(sort.size());
    for (SortOrder order : sort) {
      paths.add(resolvePath(root, order.property()));
    }
    List<Selection<?>> selections = new ArrayList<>(paths.size() + 1);
    selections.add(root);
    selections.addAll(paths);
    query.multiselect(selections);

    List<Predicate> where = new ArrayList<>();
    if (specification != null) {
      Predicate selected = specification.toPredicate(root, query, builder);
      if (selected != null) {
        where.add(selected);
      }
    }
    if (request.after() != null) {
      where.add(after(builder, sort, paths, request.after()));
    } else if (request.afterRow() != null) {
      where.add(after(builder, sort, paths, keyOfRow(sort, request.afterRow())));
    }
    query.where(where.toArray(Predicate[]::new));
    List<Order> orders = new ArrayList<>(sort.size());
    for (int index = 0; index < sort.size(); index++) {
      orders.add(
          sort.get(index).direction() == SortDirection.ASCENDING
              ? builder.asc(paths.get(index))
              : builder.desc(paths.get(index)));
    }
    query.orderBy(orders);

    var slice =
        QuerySlice.read(
            entityManager().createQuery(query).setFirstResult(initialOffset),
            request.limit(),
            row -> row.get(0, entityClass()),
            row -> keysetValues(row, sort));
    return new KeysetPage<>(slice.items(), slice.next());
  }

  private List<String> keysetValues(Tuple row, List<SortOrder> sort) {
    List<String> key = new ArrayList<>(sort.size());
    for (int index = 0; index < sort.size(); index++) {
      Object value = row.get(index + 1);
      if (value == null) {
        throw new IllegalStateException(
            entityClass().getSimpleName()
                + "."
                + sort.get(index).property()
                + " is null on a row; a keyset-paged list sorts only by non-null attributes");
      }
      key.add(KeysetValues.format(value));
    }
    return key;
  }

  /** The sort values of the row a row-anchored page resumes after. */
  private List<String> keyOfRow(List<SortOrder> sort, String identifier) {
    var builder = entityManager().getCriteriaBuilder();
    Attribute<? super T, ?> id = identifierAttribute();
    Object idValue = KeysetValues.parse(id.getJavaType(), identifier, id.getName());
    CriteriaQuery<Tuple> query = builder.createTupleQuery();
    Root<T> root = query.from(entityClass());
    List<Selection<?>> selections = new ArrayList<>(sort.size());
    for (SortOrder order : sort) {
      selections.add(resolvePath(root, order.property()));
    }
    query.multiselect(selections).where(builder.equal(root.get(id.getName()), idValue));
    List<Tuple> rows = entityManager().createQuery(query).setMaxResults(1).getResultList();
    if (rows.isEmpty()) {
      throw new InvalidKeysetCursorException(
          "The " + entityClass().getSimpleName() + " this cursor resumes after no longer exists");
    }
    List<String> key = new ArrayList<>(sort.size());
    for (int index = 0; index < sort.size(); index++) {
      Object value = rows.get(0).get(index);
      if (value == null) {
        throw new IllegalStateException(
            entityClass().getSimpleName()
                + "."
                + sort.get(index).property()
                + " is null on a row; a keyset-paged list sorts only by non-null attributes");
      }
      key.add(KeysetValues.format(value));
    }
    return key;
  }

  private List<SortOrder> keysetSort(List<SortOrder> requested) {
    String identifier = identifierAttribute().getName();
    List<SortOrder> sort = new ArrayList<>(requested);
    if (sort.isEmpty() || !sort.get(sort.size() - 1).property().equals(identifier)) {
      sort.add(new SortOrder(identifier, SortDirection.ASCENDING));
    }
    return sort;
  }

  /** Rows after the key: (a > x) or (a = x and b > y) or ..., each comparison by its direction. */
  @SuppressWarnings({"unchecked", "rawtypes"})
  private Predicate after(
      jakarta.persistence.criteria.CriteriaBuilder builder,
      List<SortOrder> sort,
      List<Path<?>> paths,
      List<String> after) {
    if (after.size() != sort.size()) {
      throw new InvalidKeysetCursorException(
          "The cursor carries "
              + after.size()
              + " key values; this list sorts by "
              + sort.size()
              + " attributes");
    }
    List<Object> values = new ArrayList<>(after.size());
    for (int index = 0; index < after.size(); index++) {
      values.add(
          KeysetValues.parse(
              paths.get(index).getJavaType(), after.get(index), sort.get(index).property()));
    }
    List<Predicate> alternatives = new ArrayList<>(sort.size());
    for (int index = 0; index < sort.size(); index++) {
      List<Predicate> conjunction = new ArrayList<>(index + 1);
      for (int earlier = 0; earlier < index; earlier++) {
        conjunction.add(builder.equal(paths.get(earlier), values.get(earlier)));
      }
      Expression<Comparable> path = (Expression<Comparable>) paths.get(index);
      Comparable value = (Comparable) values.get(index);
      conjunction.add(
          sort.get(index).direction() == SortDirection.ASCENDING
              ? builder.greaterThan(path, value)
              : builder.lessThan(path, value));
      alternatives.add(builder.and(conjunction.toArray(Predicate[]::new)));
    }
    return builder.or(alternatives.toArray(Predicate[]::new));
  }

  public long count() {
    var builder = entityManager().getCriteriaBuilder();
    CriteriaQuery<Long> query = builder.createQuery(Long.class);
    Root<T> root = query.from(entityClass());
    query.select(builder.count(root));
    return entityManager().createQuery(query).getSingleResult();
  }

  public void flush() {
    entityManager().flush();
  }

  public void clear() {
    entityManager().clear();
  }

  public void detach(T entity) {
    entityManager().detach(Objects.requireNonNull(entity, "entity"));
  }

  public jakarta.persistence.criteria.CriteriaBuilder criteriaBuilder() {
    return entityManager().getCriteriaBuilder();
  }

  public CriteriaQuery<T> criteriaQuery() {
    return criteriaBuilder().createQuery(entityClass());
  }

  public Root<T> root(CriteriaQuery<T> query) {
    return query.from(entityClass());
  }

  protected final Path<?> identifierPath(Root<T> root) {
    return root.get(identifierAttribute().getName());
  }

  private EntityType<T> entityType() {
    return entityManager().getMetamodel().entity(entityClass());
  }

  private Attribute<? super T, ?> identifierAttribute() {
    EntityType<T> type = entityType();
    return type.getId(type.getIdType().getJavaType());
  }

  private Path<?> resolvePath(Root<T> root, String property) {
    Objects.requireNonNull(property, "property");
    String[] segments = property.split("\\.", -1);
    Path<?> path = root;
    ManagedType<?> managedType = entityType();
    for (int index = 0; index < segments.length; index++) {
      String segment = segments[index];
      if (segment.isBlank()) {
        throw new IllegalArgumentException("Property path contains an empty segment: " + property);
      }
      final Attribute<?, ?> attribute;
      try {
        attribute = managedType.getAttribute(segment);
      } catch (IllegalArgumentException missing) {
        throw new IllegalArgumentException(
            "Unknown persistent attribute " + segment + " in property path " + property, missing);
      }
      path = path.get(segment);
      if (index < segments.length - 1) {
        if (!attribute.isAssociation()) {
          throw new IllegalArgumentException(
              "Non-association attribute " + segment + " cannot be traversed in " + property);
        }
        managedType = entityManager().getMetamodel().managedType(attribute.getJavaType());
      }
    }
    return path;
  }

  private I requireId(I id) {
    return Objects.requireNonNull(id, "id");
  }
}
