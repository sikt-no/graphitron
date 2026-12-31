-- Rewrite-test database schema: Sakila-inspired subset owned by this project.
-- Extend freely as new test cases require.

CREATE TYPE mpaa_rating AS ENUM ('G', 'PG', 'PG-13', 'R', 'NC-17');

-- -------------------------
-- Lookup / reference tables
-- -------------------------

CREATE TABLE language (
    language_id  serial      PRIMARY KEY,
    name         char(20)    NOT NULL,
    last_update  timestamp   NOT NULL DEFAULT now()
);

CREATE TABLE country (
    country_id   serial      PRIMARY KEY,
    country      varchar(50) NOT NULL,
    last_update  timestamp   NOT NULL DEFAULT now()
);

CREATE TABLE city (
    city_id      serial      PRIMARY KEY,
    city         varchar(50) NOT NULL,
    country_id   int         NOT NULL REFERENCES country(country_id),
    last_update  timestamp   NOT NULL DEFAULT now()
);

CREATE TABLE address (
    address_id   serial      PRIMARY KEY,
    address      varchar(50) NOT NULL,
    address2     varchar(50),
    district     varchar(20) NOT NULL,
    city_id      int         NOT NULL REFERENCES city(city_id),
    postal_code  varchar(10),
    phone        varchar(20) NOT NULL DEFAULT '',
    last_update  timestamp   NOT NULL DEFAULT now()
);

-- -------------------------
-- Store / staff  (circular FK resolved with ALTER TABLE)
-- -------------------------

CREATE TABLE store (
    store_id          serial  PRIMARY KEY,
    address_id        int     NOT NULL REFERENCES address(address_id),
    last_update       timestamp NOT NULL DEFAULT now()
);

CREATE TABLE staff (
    staff_id     serial      PRIMARY KEY,
    first_name   varchar(45) NOT NULL,
    last_name    varchar(45) NOT NULL,
    address_id   int         NOT NULL REFERENCES address(address_id),
    email        varchar(50),
    store_id     int         NOT NULL REFERENCES store(store_id),
    active       boolean     NOT NULL DEFAULT true,
    username     varchar(16) NOT NULL,
    last_update  timestamp   NOT NULL DEFAULT now()
);

ALTER TABLE store ADD COLUMN manager_staff_id int REFERENCES staff(staff_id);

-- -------------------------
-- Customer
-- -------------------------

CREATE TABLE customer (
    customer_id  serial      PRIMARY KEY,
    store_id     int         NOT NULL REFERENCES store(store_id),
    first_name   varchar(45) NOT NULL,
    last_name    varchar(45) NOT NULL,
    email        varchar(50),
    address_id   int         NOT NULL REFERENCES address(address_id),
    activebool   boolean     NOT NULL DEFAULT true,
    create_date  date        NOT NULL DEFAULT current_date,
    last_update  timestamp   DEFAULT now(),
    active       integer
);

-- -------------------------
-- Actor
-- -------------------------

CREATE TABLE actor (
    actor_id    serial      PRIMARY KEY,
    first_name  varchar(45) NOT NULL,
    last_name   varchar(45) NOT NULL,
    last_update timestamp   NOT NULL DEFAULT now()
);

CREATE INDEX idx_actor_last_name ON actor(last_name);

-- -------------------------
-- Film / category
-- -------------------------

CREATE TABLE film (
    film_id                serial          PRIMARY KEY,
    title                  varchar(255)    NOT NULL,
    description            text,
    release_year           int,
    language_id            int             NOT NULL REFERENCES language(language_id),
    original_language_id   int             REFERENCES language(language_id),
    rental_duration        smallint        NOT NULL DEFAULT 3,
    rental_rate            numeric(4,2)    NOT NULL DEFAULT 4.99,
    length                 smallint,
    replacement_cost       numeric(5,2)    NOT NULL DEFAULT 19.99,
    rating                 mpaa_rating     DEFAULT 'G',
    text_rating            varchar(10),
    last_update            timestamp       NOT NULL DEFAULT now()
);

-- The indexes real sakila puts on film, which @order(index:) and the deprecated @index name.
CREATE INDEX idx_title ON film(title);
CREATE INDEX idx_fk_language_id ON film(language_id);

-- A collation that compares text without regard to case, which @defaultOrder(fields:) names with
-- collate: so customers sort by name as a reader expects.
CREATE COLLATION case_insensitive (provider = icu, locale = 'und-u-ks-level2', deterministic = false);

-- The catalog census captures a table's and a column's database comment, and this is the only
-- place in the fixture that declares any, so it is what pins that path from the database through
-- the jOOQ crawler to the MCP catalog tools' wire. Deliberately partial rather than thorough:
-- `film` carries a table comment and `actor` carries none, some of `film`'s columns carry one and
-- the rest do not, so both arms of "has a comment" are reachable at both grains without a second
-- table. Do not tidy these into completeness; the absences are the fixture.
COMMENT ON TABLE film IS 'One film in the rental catalogue.';
-- Commented so a reader of the column's description can tell a database comment from the Javadoc
-- jOOQ generates beside it. An empty description cannot distinguish the two.
COMMENT ON COLUMN film.film_id IS 'Surrogate key, stable across catalogue imports.';
-- Carries an apostrophe: the character a naive pipeline breaks on, and one a real consumer's
-- catalog certainly holds.
COMMENT ON COLUMN film.title IS 'Display title, as printed on the distributor''s case.';
-- A column named description, carrying one, so no reader downstream can confuse the two.
COMMENT ON COLUMN film.description IS 'Free-text synopsis shown to renters.';

CREATE TABLE film_actor (
    actor_id    int  NOT NULL REFERENCES actor(actor_id),
    film_id     int  NOT NULL REFERENCES film(film_id),
    last_update timestamp NOT NULL DEFAULT now(),
    PRIMARY KEY (actor_id, film_id)
);

CREATE TABLE category (
    category_id         serial      PRIMARY KEY,
    name                varchar(25) NOT NULL,
    parent_category_id  int         REFERENCES category(category_id),
    last_update         timestamp   NOT NULL DEFAULT now()
);

CREATE TABLE film_category (
    film_id      int  NOT NULL REFERENCES film(film_id),
    category_id  int  NOT NULL REFERENCES category(category_id),
    last_update  timestamp NOT NULL DEFAULT now(),
    PRIMARY KEY (film_id, category_id)
);

-- R458 slice-1 execution fixture: a single-PK table with one FK to category, so a multi-table
-- polymorphic child field on Category (Category.parentRef / Category.childRefs) can pair the
-- same-table self-FK participant with a heterogeneous sibling of uniform (1-column) PK arity.
-- film_category cannot serve that role: its composite PK trips the uniform-PK-arity rule on v1
-- multi-table interface/union fetchers.
CREATE TABLE category_label (
    category_label_id  serial       PRIMARY KEY,
    category_id        int          NOT NULL REFERENCES category(category_id),
    label              varchar(30)  NOT NULL
);

-- Two self-referencing keys on one table, employee_manager_id_fkey and employee_mentor_id_fkey: a
-- field from an employee to employees has no one key to ride and names the one it means.
CREATE TABLE employee (
    employee_id  serial       PRIMARY KEY,
    name         varchar(50)  NOT NULL,
    manager_id   int          REFERENCES employee(employee_id),
    mentor_id    int          REFERENCES employee(employee_id)
);

-- -------------------------
-- Inventory / rental / payment
-- -------------------------

CREATE TABLE inventory (
    inventory_id  serial  PRIMARY KEY,
    film_id       int     NOT NULL REFERENCES film(film_id),
    store_id      int     NOT NULL REFERENCES store(store_id),
    last_update   timestamp NOT NULL DEFAULT now()
);

CREATE TABLE rental (
    rental_id     serial    PRIMARY KEY,
    rental_date   timestamp NOT NULL,
    inventory_id  int       NOT NULL REFERENCES inventory(inventory_id),
    customer_id   int       NOT NULL REFERENCES customer(customer_id),
    return_date   timestamp,
    staff_id      int       NOT NULL REFERENCES staff(staff_id),
    last_update   timestamp NOT NULL DEFAULT now()
);

CREATE TABLE payment (
    payment_id    serial        PRIMARY KEY,
    customer_id   int           NOT NULL REFERENCES customer(customer_id),
    staff_id      int           NOT NULL REFERENCES staff(staff_id),
    rental_id     int           NOT NULL REFERENCES rental(rental_id),
    amount        numeric(5,2)  NOT NULL,
    payment_date  timestamp     NOT NULL
);

-- -------------------------
-- film_list: PK-less summary view (as a plain table for test purposes)
-- -------------------------

CREATE TABLE film_list (
    title       varchar(255),
    description text,
    category    varchar(25)
);

-- -------------------------
-- content: discriminated-interface fixture for TableInterfaceType tests.
-- content_type distinguishes FilmContent ('FILM') from ShortContent ('SHORT').
-- film_id optionally links a content entry back to a film (used by ChildField.TableInterfaceField fixture).
--
-- The discriminator column is a Postgres ENUM, not a varchar: it is one of the two
-- enum-discriminated families (jti_subject.subject_kind is the other), so the typed
-- @discriminator(value:) bind and the enum cast jOOQ renders from it are exercised at the SQL
-- baseline and execution tiers rather than assumed. party_kind / fan_kind / signal_kind stay
-- varchar as the open-value-domain control group.
--
-- 'PODCAST' is a deliberate third literal with no participant type: the column's value domain
-- (closed, three literals) and the known-participant set (two) are different facts, and a content
-- row whose kind names no participant is what DmlTableInterfaceReturnExecutionTest writes to prove
-- the re-projection's discriminator filter drops it.
-- -------------------------

CREATE TYPE content_kind AS ENUM ('FILM', 'SHORT', 'PODCAST');

CREATE TABLE content (
    content_id        serial       PRIMARY KEY,
    content_type      content_kind NOT NULL,
    title             varchar(255) NOT NULL,
    length            smallint,
    short_description varchar(255),
    film_id           int          REFERENCES film(film_id),
    last_update       timestamp    NOT NULL DEFAULT now()
);

-- -------------------------
-- film_endorsement: R315 FK-reference @nodeId fixture. The FK child column
-- (endorsed_film) is deliberately named differently from the referenced parent
-- key (film.film_id), so an FK-reference @nodeId(typeName: "Film") must resolve the
-- target column through the FK constraint, not a name-match shortcut: the decoded
-- Film id lands on endorsed_film, never a same-named film_id column.
-- -------------------------

CREATE TABLE film_endorsement (
    endorsement_id  serial        PRIMARY KEY,
    endorsed_film   int           NOT NULL REFERENCES film(film_id),
    note            varchar(255)
);

-- -------------------------
-- film_bookmark: a global table whose reference onto film.film_id is nullable. Under the
-- multi-tenant fixture's film_id tenant column a bookmark's film names the tenant holding that
-- film, and a bookmark of no film names no tenant: its batched children answer the empty value
-- without taking a connection. film_endorsement cannot serve that case, its reference is NOT NULL.
-- bookmarked_film defaults to film 3 so an INSERT that leaves the column out is told apart from one
-- that writes it NULL by the stored row alone.
-- -------------------------

CREATE TABLE film_bookmark (
    bookmark_id     serial        PRIMARY KEY,
    bookmarked_film int           DEFAULT 3 REFERENCES film(film_id),
    note            varchar(255)
);

-- -------------------------
-- film_shelf / shelf_item: a global parent whose child connection is a tenant's rows told apart by a
-- discriminator. Under the multi-tenant fixture's film_id tenant column film_shelf is global (no
-- film_id column) and shelf_item is a tenant's table. shelf_item's key onto its shelf lands its
-- film_id, the tenant column, on the shelf's tenant_film, so a shelf's items lie in the tenant its
-- tenant_film names, read by its parent row's tenant. tenant_film is the second column of the shelf's
-- primary key, so the tenant is read off the key the shelves are batched by at a position other than
-- the first. item_kind tells a BOOK from a DISC.
-- -------------------------

CREATE TABLE film_shelf (
    shelf_no    int          NOT NULL,
    tenant_film int          NOT NULL,
    label       varchar(64)  NOT NULL,
    PRIMARY KEY (shelf_no, tenant_film)
);

CREATE TABLE shelf_item (
    item_id     serial       PRIMARY KEY,
    item_kind   varchar(10)  NOT NULL,
    title       varchar(255) NOT NULL,
    shelf_no    int          NOT NULL,
    film_id     int          NOT NULL,
    CONSTRAINT shelf_item_shelf_fkey
        FOREIGN KEY (shelf_no, film_id) REFERENCES film_shelf (shelf_no, tenant_film)
);

-- -------------------------
-- film_rack / rack_slot: a global parent whose tenant's rows are found by a unique key that is not its
-- primary key. Under the multi-tenant fixture's film_id tenant column film_rack is global (no film_id
-- column) and rack_slot is a tenant's table. rack_slot's key onto its rack lands its film_id, the
-- tenant column, on the rack's rack_film, a unique key beside the primary key rack_id, so a rack's
-- slots lie in the tenant its rack_film names; each slot names the film it holds by slot_film.
-- -------------------------

CREATE TABLE film_rack (
    rack_id   int          PRIMARY KEY,
    rack_film int          NOT NULL,
    label     varchar(64)  NOT NULL,
    CONSTRAINT film_rack_rack_film_key UNIQUE (rack_film)
);

CREATE TABLE rack_slot (
    slot_id   int          PRIMARY KEY,
    film_id   int          NOT NULL,
    slot_film int          NOT NULL,
    CONSTRAINT rack_slot_rack_fkey FOREIGN KEY (film_id) REFERENCES film_rack (rack_film),
    CONSTRAINT rack_slot_slot_film_fkey FOREIGN KEY (slot_film) REFERENCES film (film_id)
);

-- -------------------------
-- jti_subject (+ jti_app_account, jti_person): R389 COMPOSITE-shared-key discriminated joined-table
-- (class-table) inheritance fixture (the composite counterpart of the single-column party fixture
-- below). A discriminated base table (jti_subject, carrying the subject_kind discriminator) plus one
-- detail table per concrete kind. Each detail table's composite PRIMARY KEY (jti_subject_id,
-- subject_kind) IS its composite FK to the base — the composite-key form of the PK=FK invariant.
-- The composite key re-declares the discriminator column (subject_kind) on the detail table — the
-- dimension no other discriminated fixture has. With that column present on a joined table, an
-- unqualified discriminator reference in the generated interface fetcher's SELECT projection,
-- LEFT JOIN ON-clause, and WHERE filter is ambiguous and PostgreSQL rejects the query
-- ("column reference \"subject_kind\" is ambiguous"); the qualified discriminator (hardened by R388)
-- removes it, and R389 preserves that stress under a participant declaring its own detail @table.
-- The UNIQUE(jti_subject_id, subject_kind) on the base backs the detail composite FK. Each detail
-- table also has a detail-only column (client_id / full_name) projected off the detail alias.
--
-- The discriminator is a Postgres ENUM here (content.content_type is the other enum-discriminated
-- family), which puts the joined-detail LEFT JOIN's ON-clause discriminator equality on the enum
-- arm: that comparison site has no other enum-capable fixture, and its operand has to bind through
-- the column's own data type for PostgreSQL to accept it. The detail tables re-declare the column
-- in their composite key, so they carry the same enum type.
-- -------------------------

CREATE TYPE subject_kind AS ENUM ('APP', 'PERSON');

CREATE TABLE jti_subject (
    jti_subject_id  serial       PRIMARY KEY,
    subject_kind    subject_kind NOT NULL,
    display_name    varchar(255) NOT NULL,
    UNIQUE (jti_subject_id, subject_kind)
);

-- R389: the detail tables carry the composite primary key (jti_subject_id, subject_kind), which IS
-- their composite foreign key to the base — the composite-key form of the PK=FK invariant. This makes
-- the base->detail join single-valued and lets each concrete type declare its own detail @table with
-- the shared key columns present on the detail too (so subjectId / subjectKind need no @reference; only
-- the base-only displayName does).
CREATE TABLE jti_app_account (
    jti_subject_id  int          NOT NULL,
    subject_kind    subject_kind NOT NULL,
    client_id       varchar(255),
    PRIMARY KEY (jti_subject_id, subject_kind),
    CONSTRAINT jti_app_account_subject_fk
        FOREIGN KEY (jti_subject_id, subject_kind) REFERENCES jti_subject (jti_subject_id, subject_kind)
);

CREATE TABLE jti_person (
    jti_subject_id  int          NOT NULL,
    subject_kind    subject_kind NOT NULL,
    full_name       varchar(255),
    PRIMARY KEY (jti_subject_id, subject_kind),
    CONSTRAINT jti_person_subject_fk
        FOREIGN KEY (jti_subject_id, subject_kind) REFERENCES jti_subject (jti_subject_id, subject_kind)
);

-- -------------------------
-- party (+ party_individual, party_company): R389 single-column discriminated joined-table
-- (class-table) inheritance fixture. A discriminated base table (party, carrying the party_kind
-- discriminator and the base-only shared column display_name) plus one detail table per concrete
-- kind. Each detail table's own primary key IS its foreign key to party(party_id): a single-column
-- shared primary key, the simplest form of the PK=FK invariant R389 requires. Authored the R389
-- way, each concrete type declares its own detail @table; its base-only inherited field
-- (displayName) carries @reference back to party, and its own columns (birth_date / org_number)
-- live on the detail table.
-- -------------------------

-- party_circle: a parent of party rows, so a list of the joined-table Party interface read under a
-- parent has a table to be read under. A party belongs to at most one circle.
CREATE TABLE party_circle (
    circle_id    int          PRIMARY KEY,
    circle_name  varchar(255) NOT NULL
);

CREATE TABLE party (
    party_id     serial       PRIMARY KEY,
    -- Deliberately varchar, not an enum: this is the open-value-domain control for the two
    -- enum-discriminated families (content.content_type, jti_subject.subject_kind), and the only
    -- varchar discriminator with SQL baseline pins on both rendered comparison forms (the IN filter
    -- and the joined-detail ON clause). Those pins must stay byte-identical when the enum families'
    -- move to a cast; a diff there is a defect, not test maintenance.
    party_kind   varchar(20)  NOT NULL,   -- discriminator: 'INDIVIDUAL' | 'COMPANY'
    display_name varchar(255) NOT NULL,
    circle_id    int          CONSTRAINT party_circle_fk REFERENCES party_circle (circle_id)
);

CREATE TABLE party_individual (
    party_id   int  PRIMARY KEY REFERENCES party(party_id),
    birth_date date
);

CREATE TABLE party_company (
    party_id   int          PRIMARY KEY REFERENCES party(party_id),
    org_number varchar(64)
);

-- -------------------------
-- jti_event (+ jti_event_note, jti_event_flag, jti_event_tag, jti_event_mark): the fixture for a
-- participant's join to its base table, the foreign key from a detail table back to the base whose
-- columns cover the detail table's primary key or a unique constraint of it. No seed rows: the store
-- reads the catalog alone.
--
-- jti_event_note holds two foreign keys to jti_event: jti_event_note_event_fk, composite, whose
-- columns contain the detail primary key (event_id), and jti_event_note_changed_by_fk, an audit
-- column that does not. Only the first is an identity join, so inference picks it.
--
-- jti_event_flag holds two foreign keys to jti_event that both contain its primary key, so
-- inference is ambiguous and only a declared @discriminator(reference:) resolves it.
--
-- jti_event_tag has a surrogate primary key of its own, and its one foreign key to jti_event has
-- columns covering its UNIQUE event_id rather than its primary key: still an identity join, each base
-- row specialised by at most one tag row. jti_event_mark is the near miss, the same shape with
-- event_id neither its primary key nor unique, so no key of it is covered and nothing joins it.
--
-- jti_event_memo's foreign key to jti_event, on (event_id, event_kind), covers both its primary key
-- event_id and its UNIQUE (event_id, event_kind): the join names the primary key as the key it
-- covers. jti_event_badge's covers two unique constraints and not its surrogate primary key: the join
-- names the first of the two by name. jti_event_memo also specialises a second base, jti_ledger, by
-- jti_event_memo_ledger_fk on event_id, so a participant on it can implement an interface over each.
--
-- jti_event_stream is a parent of events: jti_event.stream_id references it, so a stream's events are
-- a child connection over the discriminated interface on jti_event, read per stream.
--
-- jti_event_note's language_id is no foreign key: a participant's @construct fills a stub from it.
--
-- jti_entry (+ jti_entry_detail) is a base whose rows are identified by (entry_no, entry_kind), entry_no
-- repeating across kinds, and a detail table keyed by entry_no alone whose foreign key (entry_no,
-- entry_kind) references that unique pair: the key the foreign key covers, entry_no, meets two base
-- rows, so a participant row is looked up by every column of the foreign key, not by the key alone.
-- -------------------------

CREATE TABLE jti_event_stream (
    stream_id   int         PRIMARY KEY,
    stream_name varchar(64) NOT NULL
);

CREATE TABLE jti_event (
    event_id    serial      PRIMARY KEY,
    event_kind  varchar(20) NOT NULL,
    title       varchar(255),
    stream_id   int,
    UNIQUE (event_id, event_kind),
    CONSTRAINT jti_event_stream_fk
        FOREIGN KEY (stream_id) REFERENCES jti_event_stream (stream_id)
);

CREATE TABLE jti_event_note (
    event_id    int         PRIMARY KEY,
    event_kind  varchar(20) NOT NULL,
    note        text,
    changed_by  int,
    language_id int,
    CONSTRAINT jti_event_note_event_fk
        FOREIGN KEY (event_id, event_kind) REFERENCES jti_event (event_id, event_kind),
    CONSTRAINT jti_event_note_changed_by_fk
        FOREIGN KEY (changed_by) REFERENCES jti_event (event_id)
);

CREATE TABLE jti_event_flag (
    event_id    int         PRIMARY KEY,
    event_kind  varchar(20) NOT NULL,
    flagged     boolean,
    CONSTRAINT jti_event_flag_event_id_fk
        FOREIGN KEY (event_id) REFERENCES jti_event (event_id),
    CONSTRAINT jti_event_flag_event_fk
        FOREIGN KEY (event_id, event_kind) REFERENCES jti_event (event_id, event_kind)
);

CREATE TABLE jti_event_tag (
    jti_event_tag_id serial      PRIMARY KEY,
    event_id         int         NOT NULL UNIQUE,
    event_kind       varchar(20) NOT NULL,
    tag              varchar(64),
    CONSTRAINT jti_event_tag_event_fk
        FOREIGN KEY (event_id, event_kind) REFERENCES jti_event (event_id, event_kind)
);

CREATE TABLE jti_event_mark (
    jti_event_mark_id serial      PRIMARY KEY,
    event_id          int         NOT NULL,
    event_kind        varchar(20) NOT NULL,
    mark              varchar(64),
    CONSTRAINT jti_event_mark_event_fk
        FOREIGN KEY (event_id, event_kind) REFERENCES jti_event (event_id, event_kind)
);

CREATE TABLE jti_ledger (
    ledger_id   int         PRIMARY KEY,
    ledger_kind varchar(20) NOT NULL,
    amount      numeric(10, 2)
);

CREATE TABLE jti_event_memo (
    event_id    int         PRIMARY KEY,
    event_kind  varchar(20) NOT NULL,
    memo        text,
    UNIQUE (event_id, event_kind),
    CONSTRAINT jti_event_memo_event_fk
        FOREIGN KEY (event_id, event_kind) REFERENCES jti_event (event_id, event_kind),
    CONSTRAINT jti_event_memo_ledger_fk
        FOREIGN KEY (event_id) REFERENCES jti_ledger (ledger_id)
);

CREATE TABLE jti_entry (
    entry_seq   serial      PRIMARY KEY,
    entry_no    int         NOT NULL,
    entry_kind  varchar(20) NOT NULL,
    label       varchar(64),
    UNIQUE (entry_no, entry_kind)
);

CREATE TABLE jti_entry_detail (
    entry_no    int         PRIMARY KEY,
    entry_kind  varchar(20) NOT NULL,
    detail      varchar(64),
    CONSTRAINT jti_entry_detail_entry_fk
        FOREIGN KEY (entry_no, entry_kind) REFERENCES jti_entry (entry_no, entry_kind)
);

CREATE TABLE jti_event_badge (
    jti_event_badge_id serial      PRIMARY KEY,
    event_id           int         NOT NULL,
    event_kind         varchar(20) NOT NULL,
    badge              varchar(64),
    CONSTRAINT jti_event_badge_event_key UNIQUE (event_id),
    CONSTRAINT jti_event_badge_event_kind_key UNIQUE (event_id, event_kind),
    CONSTRAINT jti_event_badge_event_fk
        FOREIGN KEY (event_id, event_kind) REFERENCES jti_event (event_id, event_kind)
);

-- ===========================
-- Seed data
-- ===========================

-- Actor 4 is deliberately cast in no film. A filter that reaches film through film_actor is a
-- semi-join, so a coordinate that applies it with no value supplied silently drops exactly this
-- row; without an uncast actor in the pool, "an omitted filter returns the whole collection"
-- cannot be told apart from "an omitted filter returns everything that has the relation".
INSERT INTO actor (first_name, last_name) VALUES
    ('PENELOPE', 'GUINESS'),
    ('NICK',     'WAHLBERG'),
    ('ED',       'CHASE'),
    ('JOAN',     'ORWELL');

INSERT INTO language (name) VALUES ('English'), ('Italian'), ('Japanese');

INSERT INTO country (country) VALUES ('United States'), ('Italy'), ('Japan');

INSERT INTO city (city, country_id) VALUES
    ('Lethbridge', 1),
    ('Rome',       2),
    ('Tokyo',      3);

INSERT INTO address (address, district, city_id) VALUES
    ('47 MySakila Drive',   'Alberta', 1),
    ('28 MySQL Boulevard',  'Lazio',   2),
    ('23 Workhaven Lane',   'Alberta', 1),
    -- address_id 4: intentionally occupant-free (no store/staff/customer references it). The R367
    -- execution test points AddressOccupantCarrier at this hub so the single-cardinality polymorphic
    -- fetcher's empty-stage-1 null-payload arm is exercised (a non-null carrier over an empty hub),
    -- not the null-carrier short-circuit. District is distinct from 'Alberta'/'Lazio' so it cannot
    -- perturb the district-filter tests.
    ('1 Empty Hub Road',    'Tasmania', 1);

INSERT INTO store (address_id) VALUES (1), (2);

INSERT INTO staff (first_name, last_name, address_id, email, store_id, active, username) VALUES
    ('Mike', 'Hillyer',  3, 'mike.hillyer@example.com',  1, true, 'mike'),
    ('Jon',  'Stephens', 2, 'jon.stephens@example.com',  2, true, 'jon');

UPDATE store SET manager_staff_id = 1 WHERE store_id = 1;
-- store_id = 2 intentionally left with manager_staff_id = NULL to exercise the
-- null-FK short-circuit in single-cardinality @splitQuery fetchers; see
-- plan-single-cardinality-split-query.md §4 and Store.manager in schema.graphqls.

-- 3 active, 2 inactive customers
INSERT INTO customer (store_id, first_name, last_name, email, address_id, activebool, active) VALUES
    (1, 'Mary',      'Smith',    'mary.smith@example.com',      1, true,  1),
    (1, 'Patricia',  'Johnson',  'patricia.johnson@example.com', 2, true,  1),
    (2, 'Linda',     'Williams', 'linda.williams@example.com',   3, true,  1),
    (1, 'Barbara',   'Jones',    'barbara.jones@example.com',    1, false, 0),
    (2, 'Elizabeth', 'Brown',    'elizabeth.brown@example.com',  2, false, 0);

-- Films spanning all ratings and a range of rental rates. ACADEMY DINOSAUR's text_rating is a
-- value the TextRating enum does not name, which reads as null (not an error) through
-- Film.textRating and Inventory.filmTextRating; no textRating filter test counts it.
INSERT INTO film (title, description, release_year, language_id, rental_rate, rating, text_rating, length) VALUES
    ('ACADEMY DINOSAUR', 'A Epic Drama',         2006, 1, 0.99, 'PG',    'UNRATED', 86),
    ('ACE GOLDFINGER',   'A Thrilling Saga',     2006, 1, 4.99, 'G',     'G',     48),
    ('ADAPTATION HOLES', 'A Quirky Comedy',      2006, 1, 2.99, 'NC-17', 'NC-17', 50),
    ('AFFAIR PREJUDICE', 'A Classic Romance',    2006, 1, 2.99, 'G',     'G',    117),
    ('AGENT TRUMAN',     'An Action Adventure',  2006, 1, 2.99, 'PG',    'PG',   169);

-- Original languages for ordering by a column on a related table (film.original_language_id is a
-- nullable FK to language). By language name that is English (5), Italian (2 and 3, a tie the
-- appended film_id breaks), Japanese (1), and film 4 has none, so it sorts on NULL, last.
UPDATE film SET original_language_id = 3 WHERE film_id = 1;
UPDATE film SET original_language_id = 2 WHERE film_id IN (2, 3);
UPDATE film SET original_language_id = 1 WHERE film_id = 5;

-- Self-referential category hierarchy for G5 depth-2 recursion tests:
--   Genre          (id=1)
--   ├── Action     (id=2, parent=1)
--   │   └── Thriller (id=5, parent=2)  -- depth-2 leaf
--   ├── Animation  (id=3, parent=1)
--   └── Comedy     (id=4, parent=1)
INSERT INTO category (name, parent_category_id) VALUES
    ('Genre',     NULL),
    ('Action',    1),
    ('Animation', 1),
    ('Comedy',    1),
    ('Thriller',  2);

INSERT INTO film_category (film_id, category_id) VALUES
    (1, 4), (2, 1), (3, 3), (4, 4), (5, 1);

-- R458 slice-1: category_label rows for the multi-table polymorphic self-FK fixture. Deliberately
-- none for category_id 2 (Action), so querying Action isolates the self-FK (CategoryNode) branch:
-- childRefs yields only its child category (Thriller), parentRef only its parent (Genre).
INSERT INTO category_label (category_id, label) VALUES
    (1, 'genre-label'), (4, 'comedy-label');

-- Cast each film with actors from the seeded actor pool (1=PENELOPE, 2=NICK, 3=ED; 4=JOAN is
-- cast in nothing and appears in no row below).
-- Used by argres Phase 2a execution tests (Film.actors inline @lookupKey via film_actor).
--   film 1 (ACADEMY DINOSAUR) → PENELOPE, NICK
--   film 2 (ACE GOLDFINGER)   → PENELOPE, ED
--   film 3 (ADAPTATION HOLES) → PENELOPE
--   film 4 (AFFAIR PREJUDICE) → NICK
--   film 5 (AGENT TRUMAN)     → ED
INSERT INTO film_actor (actor_id, film_id) VALUES
    (1, 1), (2, 1),
    (1, 2), (3, 2),
    (1, 3),
    (2, 4),
    (3, 5);

-- R61 execution-tier fixture: inventory rows linked to films 1, 2, 3 (one row per film).
-- Used by GraphQLQueryTest.inventoryById_filmRef_resolvesViaExternalFieldReturningTableRecord
-- and the FilmCardWrapper sibling test exercising the KeyLift.Accessor lift at Arity.ONE.
INSERT INTO inventory (inventory_id, film_id, store_id) VALUES
    (1, 1, 1),
    (2, 2, 1),
    (3, 3, 1);

-- content seed data: two FilmContent rows linked to films 1 and 2, two ShortContent rows.
-- short_description is populated only on SHORT rows so per-participant column isolation tests
-- can verify NULL on FILM rows.
--
-- The fifth row is a PODCAST on film 2, a kind no participant type names. It sits beside film 2's
-- FILM row so every read of film 2's content (the single filmContent included, which would raise
-- TooManyRows) shows the discriminator filter dropping it.
INSERT INTO content (content_type, title, length, short_description, film_id) VALUES
    ('FILM',    'ACADEMY DINOSAUR (extended)',  120, NULL,                  1),
    ('FILM',    'ACE GOLDFINGER (extended)',     90, NULL,                  2),
    ('SHORT',   'Sunrise',                       12, 'Dawn over a city',    NULL),
    ('SHORT',   'Interlude',                      8, 'Quiet jazz piece',    NULL),
    ('PODCAST', 'ACE GOLDFINGER (podcast)',      30, NULL,                  2);

-- jti_subject seed data: two APP subjects (with app-account detail rows) and two PERSON subjects
-- (with person detail rows). The detail rows re-state subject_kind in the composite FK, exercising
-- the discriminator-ambiguity case at runtime. display_name is on the base table; client_id /
-- full_name live only on their detail tables and are reached via the composite @reference.
INSERT INTO jti_subject (subject_kind, display_name) VALUES
    ('APP',    'Billing service'),
    ('APP',    'Reporting service'),
    ('PERSON', 'Ada Lovelace'),
    ('PERSON', 'Alan Turing');

INSERT INTO jti_app_account (jti_subject_id, subject_kind, client_id) VALUES
    (1, 'APP', 'billing-client-001'),
    (2, 'APP', 'reporting-client-002');

INSERT INTO jti_person (jti_subject_id, subject_kind, full_name) VALUES
    (3, 'PERSON', 'Ada Lovelace (full)'),
    (4, 'PERSON', 'Alan Turing (full)');

-- party seed data (R389 single-column shared-PK fixture): one INDIVIDUAL and one COMPANY with
-- detail rows, plus an INDIVIDUAL base row (party_id 3) with NO matching party_individual detail
-- row, so the interface query's LEFT JOIN NULL-through is asserted rather than assumed.
-- Circle 1 holds parties 1 and 2, an INDIVIDUAL and a COMPANY; circle 2 holds party 3; circle 3 none.
INSERT INTO party_circle (circle_id, circle_name) VALUES
    (1, 'Founders'),
    (2, 'Detached'),
    (3, 'Empty');

INSERT INTO party (party_kind, display_name, circle_id) VALUES
    ('INDIVIDUAL', 'Grace Hopper',        1),
    ('COMPANY',    'Sikt',                1),
    ('INDIVIDUAL', 'Detached Individual', 2);

INSERT INTO party_individual (party_id, birth_date) VALUES
    (1, DATE '1906-12-09');

INSERT INTO party_company (party_id, org_number) VALUES
    (2, 'NO-919477822');

-- film_shelf seed data: two shelves of tenant 1 and one of tenant 2, whose items are told apart by
-- item_kind; shelf 2 of tenant 1 holds one item, the others two.
INSERT INTO film_shelf (shelf_no, tenant_film, label) VALUES
    (1, 1, 'Front of tenant 1'),
    (2, 1, 'Back of tenant 1'),
    (1, 2, 'Front of tenant 2');

INSERT INTO shelf_item (item_kind, title, shelf_no, film_id) VALUES
    ('BOOK', 'Alpha guide', 1, 1),
    ('DISC', 'Alpha score', 1, 1),
    ('BOOK', 'Beta guide', 2, 1),
    ('DISC', 'Gamma score', 1, 2),
    ('BOOK', 'Gamma guide', 1, 2);

-- jti_event seed data for the discriminated root over jti_event: a NOTE with its note row, a BADGE
-- with its badge row, a PLAIN row on the base alone, a NOTE (event_id 4) with no note row, and a row
-- of a kind no participant states (event_id 5), which no read of the interface returns. Stream 1 holds
-- events 1 to 3, a NOTE, a BADGE and a PLAIN, so a page of two splits it; stream 2 holds events 4 and
-- 5, of which only the NOTE is read; stream 3 holds none.
INSERT INTO jti_event_stream (stream_id, stream_name) VALUES
    (1, 'Planning'),
    (2, 'Archive'),
    (3, 'Empty');

INSERT INTO jti_event (event_kind, title, stream_id) VALUES
    ('NOTE',  'Kickoff', 1),
    ('BADGE', 'Launch', 1),
    ('PLAIN', 'Retro', 1),
    ('NOTE',  'Detached note', 2),
    ('ARCHIVED', 'Old minutes', 2);

INSERT INTO jti_event_note (event_id, event_kind, note, language_id) VALUES
    (1, 'NOTE', 'Agenda first', 2);

-- Events of kinds Event's participants do not state, so no page of Event holds them: a MINUTES event,
-- whose participant shares jti_event_note with NOTE's, and a FLAG event, whose participant's join to
-- jti_event is declared. Both are read through Happening.
INSERT INTO jti_event (event_kind, title, stream_id) VALUES
    ('MINUTES', 'Minutes of kickoff', NULL),
    ('FLAG',    'Flagged launch', NULL);

INSERT INTO jti_event_note (event_id, event_kind, note) VALUES
    (6, 'MINUTES', 'Decisions recorded');

INSERT INTO jti_event_flag (event_id, event_kind, flagged) VALUES
    (7, 'FLAG', true);

-- Entry 1 is both an ALPHA and a BETA row of jti_entry; only the ALPHA one has a detail row, so the
-- BETA one has none, though the detail row's entry_no is its own.
INSERT INTO jti_entry (entry_no, entry_kind, label) VALUES
    (1, 'ALPHA', 'first alpha'),
    (1, 'BETA',  'first beta'),
    (2, 'BETA',  'second beta');

INSERT INTO jti_entry_detail (entry_no, entry_kind, detail) VALUES
    (1, 'ALPHA', 'alpha detail'),
    (2, 'BETA',  'beta detail');

INSERT INTO jti_event_badge (event_id, event_kind, badge) VALUES
    (2, 'BADGE', 'gold');

-- Fan-out fixture for a discriminated interface's cross-table participant field. fan_detail holds
-- MANY rows per fan_base row, and the FanAlpha participant's @reference traverses the FK in the
-- reverse orientation (base -> detail), which the direction-blind slot model accepts. Reading that
-- value through a join into the row-producing statement would multiply each base row by its detail
-- count; the generator projects it as a capped correlated subselect instead, so one base row stays
-- one entity under the list shape and the single fetch returns a row rather than raising
-- TooManyRowsException. Row counts are deliberately uneven (3 and 2) so a multiplied result would
-- differ from the entity count in more than one way.
-- fan_owner parents the discriminated fan_base rows so the batched child connection has a
-- per-parent page boundary to walk: owner 1 holds three items (a first: 2 page splits its
-- bucket), owner 2 holds one (its page is whole), and the two buckets ride one batch statement.
CREATE TABLE fan_owner (
    fan_owner_id serial      PRIMARY KEY,
    owner_name   varchar(50) NOT NULL
);
INSERT INTO fan_owner (owner_name) VALUES ('Owner A'), ('Owner B');

-- fan_target plus the two FK columns below carry the same-named-participant-field shape: each
-- participant of the fan_base interface resolves its own 'target' over its own FK, so the two
-- projections must reach the statement as two distinct terms. Seeded so a lost projection is
-- visible rather than merely suspicious: an ALPHA row's beta FK is NULL and a BETA row's alpha FK
-- is NULL, so a participant reading the other's column resolves null, and the two surviving target
-- rows carry different labels, so a participant reading the other's non-null column resolves
-- visibly wrong data.
CREATE TABLE fan_target (
    fan_target_id serial      PRIMARY KEY,
    target_label  varchar(50) NOT NULL
);
INSERT INTO fan_target (target_label) VALUES ('Alpha target'), ('Beta target');

CREATE TABLE fan_base (
    fan_base_id     serial      PRIMARY KEY,
    fan_kind        varchar(10) NOT NULL,
    fan_owner_id    integer     REFERENCES fan_owner(fan_owner_id),
    alpha_target_id integer     REFERENCES fan_target(fan_target_id),
    beta_target_id  integer     REFERENCES fan_target(fan_target_id),
    label           varchar(50) NOT NULL
);
INSERT INTO fan_base (fan_kind, fan_owner_id, alpha_target_id, beta_target_id, label) VALUES
    ('ALPHA', 1, 1, NULL, 'Alpha one'), ('BETA', 1, NULL, 2, 'Beta one'),
    ('ALPHA', 1, 1, NULL, 'Alpha two'), ('BETA', 2, NULL, 2, 'Beta two');

CREATE TABLE fan_detail (
    fan_detail_id serial      PRIMARY KEY,
    fan_base_id   integer     NOT NULL REFERENCES fan_base(fan_base_id),
    note          varchar(50) NOT NULL
);
INSERT INTO fan_detail (fan_base_id, note) VALUES
    (1, 'alpha-note-1'), (1, 'alpha-note-2'), (1, 'alpha-note-3'),
    (2, 'beta-note-1'),  (2, 'beta-note-2');

-- fan_mark is fan_target's argument-carrying counterpart: a participant-local field that is a
-- paginated LIST, so its emitted arm reads the runtime 'first' off the canonical SelectedField and
-- the occurrence bucket carries an argument consistency guard. One child table reached over two
-- FKs, so each participant declares its own 'marks' path out of fan_base, exactly as each declares
-- its own 'target'. The interface-declared 'details' cannot carry this shape: every arm merges
-- every occurrence of an interface-declared key, so per-type argument divergence there stays a
-- client error, and only a participant-local key can show the relaxation.
--
-- Row counts are per participant and deliberately unequal (3 for the ALPHA row, 3 for the BETA
-- row, one each for the second pair) so a query asking 'first: 1' on one type and 'first: 2' on
-- the other resolves two different page sizes: an arm serving the sibling's argument, or dropping
-- the limit, reads a count no other reading produces. The labels name their own participant, so a
-- cross-participant read is visibly wrong rather than merely short.
CREATE TABLE fan_mark (
    fan_mark_id   serial      PRIMARY KEY,
    alpha_base_id integer     REFERENCES fan_base(fan_base_id),
    beta_base_id  integer     REFERENCES fan_base(fan_base_id),
    mark_label    varchar(50) NOT NULL
);
INSERT INTO fan_mark (alpha_base_id, beta_base_id, mark_label) VALUES
    (1, NULL, 'alpha-mark-1'), (1, NULL, 'alpha-mark-2'), (1, NULL, 'alpha-mark-3'),
    (3, NULL, 'alpha-mark-4'),
    (NULL, 2, 'beta-mark-1'),  (NULL, 2, 'beta-mark-2'),  (NULL, 2, 'beta-mark-3'),
    (NULL, 4, 'beta-mark-4');

-- The probe that makes a discriminated participant's wasted subquery observable: a participant's
-- condition hop joins fan_target on this function's result, so the function runs whenever that
-- subquery runs. It hands back p_target_id for a row of the expected kind and raises for any other,
-- so a statement that computes one participant's subquery for another participant's row fails.
-- The result is the hop's only qual reading the outer row, so the planner cannot skip the call by
-- ordering a cheaper qual first: the subquery's scan needs it as its key. STABLE, so it is called
-- per execution rather than folded at plan time.
CREATE OR REPLACE FUNCTION public.fan_kind_probe(
    p_kind      varchar,
    p_expected  varchar,
    p_target_id integer
) RETURNS integer
LANGUAGE plpgsql STABLE
AS $$
BEGIN
    IF p_kind IS DISTINCT FROM p_expected THEN
        RAISE EXCEPTION 'fan_kind_probe: a % subquery ran for a % row', p_expected, p_kind;
    END IF;
    RETURN p_target_id;
END
$$;

-- A code table named like its code column, the lookup shape real schemas use for event types:
-- milestone_event.milestone is both the discriminator and the FK to milestone(milestone), so a
-- participant's object-typed @reference to the milestone row shares its field name with a column of
-- the discriminated base. The field reads the milestone row, not that column; milestone.label lives
-- only on the code table, so a scalar @reference over the same FK reads it across as a cross column.
-- Labels differ from the codes so a read of the base column where the row was asked for is visible.
CREATE TABLE milestone (
    milestone varchar(20) PRIMARY KEY,
    label     varchar(50) NOT NULL
);
INSERT INTO milestone (milestone, label) VALUES ('OPENED', 'Case opened'), ('CLOSED', 'Case closed');

CREATE TABLE milestone_event (
    milestone_event_id serial      PRIMARY KEY,
    milestone          varchar(20) NOT NULL REFERENCES milestone(milestone),
    note               varchar(50) NOT NULL
);
INSERT INTO milestone_event (milestone, note) VALUES
    ('OPENED', 'first'), ('CLOSED', 'second'), ('OPENED', 'third');

-- Composite-PK participants in @asConnection multi-table polymorphic. paged_a + paged_b share a
-- (Integer, Integer) composite PK shape, so the polymorphic emitter orders and seeks the union on
-- the key columns (k1, k2) then the type name. Seven rows (3 + 4) paginate with default first: 3;
-- B-1-10 sorts after B-1-3 by key, where a text rendering of the key would put it first.
-- paged_group is the parent both reference on k1: it exists to put the composite-key participants
-- under a child connection (PagedGroup.items), which pages each group's rows on the whole key.
CREATE TABLE paged_group (
    k1    integer     PRIMARY KEY,
    label varchar(50) NOT NULL
);
INSERT INTO paged_group (k1, label) VALUES (1, 'G-1'), (2, 'G-2'), (3, 'G-3');

CREATE TABLE paged_a (
    k1   integer     NOT NULL REFERENCES paged_group (k1),
    k2   integer     NOT NULL,
    name varchar(50) NOT NULL,
    PRIMARY KEY (k1, k2)
);
INSERT INTO paged_a (k1, k2, name) VALUES (1, 1, 'A-1-1'), (1, 2, 'A-1-2'), (2, 1, 'A-2-1');

CREATE TABLE paged_b (
    k1   integer     NOT NULL REFERENCES paged_group (k1),
    k2   integer     NOT NULL,
    name varchar(50) NOT NULL,
    PRIMARY KEY (k1, k2)
);
INSERT INTO paged_b (k1, k2, name) VALUES (1, 1, 'B-1-1'), (1, 3, 'B-1-3'), (1, 10, 'B-1-10'), (3, 1, 'B-3-1');

-- A nullable sort column. valid_to is NULL for a period that is still valid, the realistic case of
-- an order on a column that admits NULL: such a column sorts its NULL rows last in both directions,
-- and keyset paging steps through them on the appended period_id. The non-null values repeat, three
-- rows are NULL, and at two rows a page the boundary falls inside the NULL run in both directions:
-- ascending (valid_to, period_id) is 3 6 | 1 4 | 8 2 | 5 7, descending 8 4 | 1 6 | 3 7 | 5 2.
CREATE TABLE validity_period (
    period_id integer     PRIMARY KEY,
    label     varchar(50) NOT NULL,
    valid_to  date
);
INSERT INTO validity_period (period_id, label, valid_to) VALUES
    (1, 'March-1', '2026-03-01'), (2, 'Open-2', NULL), (3, 'January-3', '2026-01-01'),
    (4, 'March-4', '2026-03-01'), (5, 'Open-5', NULL), (6, 'January-6', '2026-01-01'),
    (7, 'Open-7', NULL), (8, 'June-8', '2026-06-01');
-- An index mixing a nullable and a NOT NULL column, so an @order(index:) entry carries each
-- column's own nullability; and a view over the table, whose columns jOOQ reports as nullable
-- whatever the data holds, so a node key declared on it is still not given a null placement.
CREATE INDEX validity_period_valid_to_label_idx ON validity_period (valid_to, label);
CREATE VIEW validity_period_view AS SELECT period_id, label, valid_to FROM validity_period;

-- A grouping view keyed by no foreign key: each actor's films per category. A field reaches it
-- through a condition: hop, and a batch of actors restricts it from inside the statement only where
-- a @condition taking $parentKeys names the batch's actor ids on the view's own column, which the
-- planner pushes into the GROUP BY; joined to the batch alone, it counts every actor's films.
CREATE VIEW actor_category_film_count AS
    SELECT fa.actor_id, fc.category_id, count(*)::integer AS film_count
      FROM film_actor fa
      JOIN film_category fc ON fc.film_id = fa.film_id
     GROUP BY fa.actor_id, fc.category_id;

-- The same view keyed the way a consumer keys one: the jOOQ codegen gives it a synthetic primary key
-- on (actor_id, category_id) and a foreign key actor_category_film_count_keyed_actor_id_fkey to
-- actor, so a field reaches it in one hop keyed on columns. A batch of actors then restricts the
-- view's actor_id to the batch's values from inside the generated statement, with no condition
-- method, and the planner pushes that into the GROUP BY.
CREATE VIEW actor_category_film_count_keyed AS
    SELECT fa.actor_id, fc.category_id, count(*)::integer AS film_count
      FROM film_actor fa
      JOIN film_category fc ON fc.film_id = fa.film_id
     GROUP BY fa.actor_id, fc.category_id;

-- Order columns whose value Java does not carry exactly, for the connection cursor: the database
-- writes such a column's cursor element and reads it back. Neighbouring rows differ only in what a
-- Java reading loses, so a cursor read back through Java repeats or skips a row. jOOQ's PostgreSQL
-- extensions are on the codegen classpath, so each column is typed as a consumer with them sees it.
--
-- cursor_period is keyed on a tstzrange, read as OffsetDateTimeRange, which has no way to say
-- infinity: a range ending in infinity reads as one with no upper bound, which Postgres orders after
-- it, and a lower bound of -infinity as none, which it orders before it. 'empty' sorts first.
CREATE TABLE cursor_subject (
    subject_id integer     PRIMARY KEY,
    name       varchar(50) NOT NULL
);
INSERT INTO cursor_subject (subject_id, name) VALUES (1, 'One'), (2, 'Two'), (3, 'Three');
CREATE TABLE cursor_period (
    row_id       integer   NOT NULL UNIQUE,
    subject_id   integer   NOT NULL REFERENCES cursor_subject (subject_id),
    valid_period tstzrange NOT NULL,
    PRIMARY KEY (subject_id, valid_period)
);
INSERT INTO cursor_period (row_id, subject_id, valid_period) VALUES
    (1, 1, '[2021-01-01 00:00:00+01,infinity)'),
    (2, 1, '[2021-01-01 00:00:00+01,)'),
    (3, 1, '[-infinity,2021-01-01 00:00:00+01)'),
    (4, 1, '(,2021-01-01 00:00:00+01)'),
    (5, 1, '[2020-01-01 00:00:00+01,2021-01-01 00:00:00+01)'),
    (6, 1, 'empty'),
    (7, 2, '[2022-06-01 00:00:00+00,infinity)'),
    (8, 2, '[2022-06-01 00:00:00+00,)'),
    (9, 2, '[2022-01-01 00:00:00+00,2022-06-01 00:00:00+00)');
-- Two tables keyed on bytea, the participants of one union. A Java reading writes the array's
-- identity text, [B@..., whose bytes 5B 42 40 fall among the keys, so a page read back through it
-- skips or repeats rows; the keys of the two tables also tie, which __typename breaks.
CREATE TABLE cursor_blob_a (
    blob_key bytea   PRIMARY KEY,
    row_id   integer NOT NULL UNIQUE,
    owner_id integer NOT NULL REFERENCES cursor_subject (subject_id)
);
INSERT INTO cursor_blob_a (blob_key, row_id, owner_id) VALUES
    ('\x01', 101, 1), ('\x5b', 102, 1), ('\x5b42', 103, 1), ('\x5c', 104, 1), ('\xff', 105, 2);
CREATE TABLE cursor_blob_b (
    blob_key bytea   PRIMARY KEY,
    row_id   integer NOT NULL UNIQUE,
    owner_id integer NOT NULL REFERENCES cursor_subject (subject_id)
);
INSERT INTO cursor_blob_b (blob_key, row_id, owner_id) VALUES
    ('\x5b', 201, 1), ('\x5b4240', 202, 1), ('\x00', 203, 2), ('\x5b41', 204, 2);
-- An array, which a Java reading writes as its identity text and refuses on the way back, and a
-- time with fractions of a second, which jOOQ reads without them.
CREATE TABLE cursor_sort_value (
    row_id  integer   PRIMARY KEY,
    numbers integer[] NOT NULL,
    at_time time(6)   NOT NULL
);
INSERT INTO cursor_sort_value (row_id, numbers, at_time) VALUES
    (1, '{1,2}', '12:00:00'), (2, '{1,2,3}', '12:00:00.000001'), (3, '{1,3}', '12:00:00.5'),
    (4, '{2}', '12:00:01'), (5, '{}', '11:59:59.999999');
-- A macaddr, which the extensions do not bind, so jOOQ types it Object and a Java seek binds a
-- string Postgres cannot compare with it; and a daterange with an infinity bound, which jOOQ fails
-- to read at all, so it pages only while nothing reads it into Java.
CREATE TABLE cursor_sort_text (
    row_id integer   PRIMARY KEY,
    mac    macaddr   NOT NULL,
    span   daterange NOT NULL
);
INSERT INTO cursor_sort_text (row_id, mac, span) VALUES
    (1, '08:00:2b:01:02:03', '[2020-01-01,infinity)'), (2, '08:00:2b:01:02:04', '[2020-01-01,)'),
    (3, '08:00:2b:01:02:02', '[2019-01-01,2020-01-01)'), (4, '00:00:00:00:00:01', '[-infinity,2019-01-01)');

-- R36 item 2 fixture: composite-PK parent for child interface @asConnection. Sakila has no
-- junction-as-parent shape (film_actor and film_category are pure junctions with no children
-- FK-referencing them), so we synthesise one. project (org_id, project_id) is the composite-PK
-- parent; project_note and project_event are single-PK children referencing it via a composite
-- FK. Exercises the B4c-2 RowN widening end-to-end (DataLoader key element widens to
-- Row2<Integer, Integer>; parentInput VALUES widens to Row3<Integer, Integer, Integer>;
-- batchedBranchJoinPredicate emits an AND-chain over (org_id, project_id)) against PostgreSQL.
CREATE TABLE project (
    org_id     integer     NOT NULL,
    project_id integer     NOT NULL,
    name       varchar(50) NOT NULL,
    PRIMARY KEY (org_id, project_id)
);
INSERT INTO project (org_id, project_id, name) VALUES
    (1, 100, 'Atlas'), (1, 101, 'Beacon'), (2, 100, 'Cipher');

CREATE TABLE project_note (
    note_id    serial      PRIMARY KEY,
    org_id     integer     NOT NULL,
    project_id integer     NOT NULL,
    body       varchar(50) NOT NULL,
    CONSTRAINT project_note_project_fkey FOREIGN KEY (org_id, project_id)
        REFERENCES project(org_id, project_id)
);
INSERT INTO project_note (org_id, project_id, body) VALUES
    (1, 100, 'Atlas-N1'), (1, 100, 'Atlas-N2'), (1, 100, 'Atlas-N3'),
    (1, 101, 'Beacon-N1'), (1, 101, 'Beacon-N2'),
    (2, 100, 'Cipher-N1');

CREATE TABLE project_event (
    event_id   serial      PRIMARY KEY,
    org_id     integer     NOT NULL,
    project_id integer     NOT NULL,
    summary    varchar(50) NOT NULL,
    CONSTRAINT project_event_project_fkey FOREIGN KEY (org_id, project_id)
        REFERENCES project(org_id, project_id)
);
INSERT INTO project_event (org_id, project_id, summary) VALUES
    (1, 100, 'Atlas-E1'),
    (1, 101, 'Beacon-E1'), (1, 101, 'Beacon-E2'),
    (2, 100, 'Cipher-E1');

-- R130 single-PK execution-tier fixture: client-supplied varchar PK (not SERIAL),
-- letting the SDL expose `id: ID! @nodeId` as a writable INSERT column. Pairs with
-- `Mutation.createKeyedNode` to exercise the ColumnField(NodeIdDecodeKeys) INSERT-arm
-- shape end-to-end (one decode local lifted to preGuard, one cell read from
-- `__insertKey_<fi>.value1()` in the values list). No seed rows — every test seeds
-- and cleans up its own.
CREATE TABLE keyed_node (
    id    varchar(64) PRIMARY KEY,
    label varchar(64) NOT NULL
);

-- R266 execution-tier fixture: the public-schema table whose UNIQUE constraint is distinct
-- from its primary key. A DELETE keyed on the unique (non-PK) `code` column drives the
-- DeleteRowsWalker's PK-or-UK match onto the UniqueKey arm end-to-end (every other Sakila
-- DELETE fixture covers the PK, so the UK arm had no execution proof). `bin_id` is the
-- surrogate PK the @node NodeId encodes for the `deleteStorageBinByCode` `: ID` return; the
-- emitted statement filters `WHERE code = ?` while `RETURNING` projects `bin_id`, so the row
-- is identified by the UK and the returned NodeId encodes the matched PK. No seed rows — the
-- execution test seeds and cleans up its own.
CREATE TABLE storage_bin (
    bin_id  serial      PRIMARY KEY,
    code    varchar(64) NOT NULL UNIQUE,
    label   varchar(64) NOT NULL
);

-- Catalog-discovery fixture: a UNIQUE constraint over the column set the primary key already
-- covers. The database declares two constraints and a catalog description reports two, which is
-- the case this table exists to make observable. A consumer matching row identity wants only
-- distinct column sets and dedups for itself; a discovery tool that dedupped was answering with
-- that consumer's rule applied to everyone. Every other fixture here pairs a primary key with a
-- UNIQUE over different columns, so the covered case had nowhere to be seen. No seed rows: nothing
-- selects from this table, and its constraint set is the whole of what it carries.
--
-- The constraint is declared by ALTER TABLE on purpose, and the inline spelling is not an option.
-- PostgreSQL's CREATE TABLE analysis silently discards a UNIQUE whose column list matches the
-- primary key declared in the same statement, so `entry_id serial PRIMARY KEY, UNIQUE (entry_id)`
-- yields one constraint and reads like two. Split across statements it yields both.
CREATE TABLE redundant_unique_key (
    entry_id  serial      PRIMARY KEY,
    label     varchar(64) NOT NULL
);

ALTER TABLE redundant_unique_key ADD CONSTRAINT redundant_unique_key_entry_id_uk UNIQUE (entry_id);

-- A primary key whose name is no Java identifier, so its generated Keys constant is not the name in
-- upper case, as every other primary key's here is: KEY_SPELLING_PKEY answers to the constant alone.
CREATE TABLE key_spelling (
    spelling_id  serial      NOT NULL,
    label        varchar(64) NOT NULL,
    CONSTRAINT "key-spelling-pkey" PRIMARY KEY (spelling_id)
);

-- Catalog-discovery fixture: one table where every list a table description carries is non-empty at
-- once. A description is projected as one query whose child lists are nested subqueries correlated to
-- the table row, and the failure mode of that shape is a child list landing on the wrong parent or
-- carrying a sibling's rows. Neither is visible unless there is something to confuse it with, so this
-- table declares a primary key and a unique constraint over different columns, two indexes over
-- different column lists, a multi-column outgoing foreign key, and an incoming one from the leaf
-- below. Every other fixture here leaves at least one of those empty, which is why the shape had
-- nowhere to be seen. No seed rows: nothing selects from these, their declarations being the whole of
-- what they carry.
--
-- The indexes are the two declared here and no others. PostgreSQL builds a unique index behind each of
-- the two constraints, and jOOQ's Table.getIndexes() excludes those, so the census reports exactly the
-- two named ones. A description listing four would mean that exclusion had stopped holding.
CREATE TABLE describe_hub (
    hub_id     integer     PRIMARY KEY,
    hub_code   varchar(64) NOT NULL,
    org_id     integer     NOT NULL,
    project_id integer     NOT NULL,
    label      varchar(64) NOT NULL,
    CONSTRAINT describe_hub_hub_code_uk UNIQUE (hub_code),
    CONSTRAINT describe_hub_project_fkey FOREIGN KEY (org_id, project_id)
        REFERENCES project(org_id, project_id)
);

CREATE INDEX describe_hub_label_idx ON describe_hub(label);
CREATE INDEX describe_hub_org_label_idx ON describe_hub(org_id, label);

CREATE TABLE describe_hub_leaf (
    leaf_id integer PRIMARY KEY,
    hub_id  integer NOT NULL,
    CONSTRAINT describe_hub_leaf_hub_fkey FOREIGN KEY (hub_id) REFERENCES describe_hub(hub_id)
);
-- Leaves two keys from a project, so a project's node id filters them through a composite key.
INSERT INTO describe_hub (hub_id, hub_code, org_id, project_id, label) VALUES
    (1, 'atlas-hub', 1, 100, 'Atlas hub'), (2, 'cipher-hub', 2, 100, 'Cipher hub');
INSERT INTO describe_hub_leaf (leaf_id, hub_id) VALUES (10, 1), (11, 1), (20, 2);

-- R338 execution-tier fixture: a parent referenced through a *non-PK unique key*, plus a child
-- whose FK targets that unique column (split_parent_tag.parent_code -> split_parent.parent_code,
-- the UNIQUE column, not the parent_id PK). A @splitQuery list field on the parent must project
-- the FK's referenced column (parent_code) into parentInput; keying off the parent PK made the
-- emitted correlation predicate reference an absent parentInput column, jOOQ resolved it to NULL,
-- and every parent silently returned zero rows. See split-query-non-pk-fk-referenced-column.md
-- (R338). The seed gives ALPHA two tags and BETA one so the execution test asserts the child rows
-- come back (not an empty list) and scatter per parent by the unique-key value, not the PK.
CREATE TABLE split_parent (
    parent_id   integer     PRIMARY KEY,
    parent_code varchar(64) NOT NULL UNIQUE,
    label       varchar(64) NOT NULL
);

CREATE TABLE split_parent_tag (
    tag_id      integer     PRIMARY KEY,
    parent_code varchar(64) NOT NULL REFERENCES split_parent(parent_code),
    tag         varchar(64) NOT NULL
);

INSERT INTO split_parent (parent_id, parent_code, label) VALUES
    (1, 'ALPHA', 'Alpha parent'),
    (2, 'BETA',  'Beta parent');

INSERT INTO split_parent_tag (tag_id, parent_code, tag) VALUES
    (1, 'ALPHA', 'a-one'),
    (2, 'ALPHA', 'a-two'),
    (3, 'BETA',  'b-one');

-- R450 execution-tier fixture: the grain proof for a hop-0 {key:, condition:} filter on a
-- single-cardinality @splitQuery. Two parents point at the SAME target row (shared FK-slot value
-- target_id=1) but carry different values in a parent-only column (include). A hop-0 filter reads
-- that parent column, so it passes for one parent and fails for the other. A slot-keyed batch (the
-- pre-R450 OnFkSlots grain) collapses both parents onto one key (target_id=1) and hands them one
-- shared verdict; parent-PK keying (OnParentJoin) distinguishes them. The filter method is typed
-- with the concrete parent/target jOOQ classes, so the pre-R450 emitter (which bound the hop-0
-- target alias as both filter parameters) additionally failed compile-spec with incompatible types.
CREATE TABLE split_filter_target (
    target_id integer     PRIMARY KEY,
    label     varchar(64) NOT NULL
);

CREATE TABLE split_filter_parent (
    parent_id integer PRIMARY KEY,
    target_id integer NOT NULL REFERENCES split_filter_target(target_id),
    include   boolean NOT NULL
);

INSERT INTO split_filter_target (target_id, label) VALUES (1, 'shared-target');

INSERT INTO split_filter_parent (parent_id, target_id, include) VALUES
    (1, 1, true),    -- passes the hop-0 filter → resolves the target
    (2, 1, false);   -- fails the hop-0 filter → resolves null, though it shares target_id=1

-- Translated FK-target @nodeId execution fixtures. A child whose foreign key targets a column
-- of the parent that is NOT the parent's node key: decoding an incoming parent id yields a node-key
-- value the child table holds nowhere, so filtering the child requires SQL to translate that key
-- into the FK's value by visiting the parent (a correlated EXISTS). The `nodeidfixture` schema
-- already carries this shape for the classifier, but it is not wired into the execution module at
-- all; these live in `public`, which the execution module's generator and the pipeline tier's
-- catalog both already read, so the coverage costs table definitions and seed rows rather than a
-- second jOOQ codegen execution. Both pairs need a matching NodeIdFixtureGenerator.METADATA entry
-- publishing __NODE_TYPE_ID / __NODE_KEY_COLUMNS (that map is keyed on the bare table name across
-- every codegen execution, so these names must not collide with a `nodeidfixture` table's).
--
-- Node metadata a class declares and graphitron cannot use: NodeIdFixtureGenerator publishes
-- __NODE_TYPE_ID on this table and no __NODE_KEY_COLUMNS, so the catalog records the attempt as
-- sql_node_metadata_unreadable rather than as metadata, and a type bound to it is warned at its
-- @table. Nothing else reads it.
CREATE TABLE node_metadata_half (
    id integer PRIMARY KEY
);

-- Node metadata naming another table's column: NodeIdFixtureGenerator publishes a key-columns array
-- holding film.film_id, a field of film, beside a film_id column of this table's own. The element is
-- a column of film whatever it is named, so the catalog records an attempt that failed rather than
-- resolving it to the local column a spelling would match.
CREATE TABLE node_metadata_foreign (
    id      integer PRIMARY KEY,
    film_id integer
);

-- A legacy node key shape the table class states: NodeIdFixtureGenerator publishes a key of id and a
-- __NODE_LEGACY_KEY_COLUMNS of (era, id), the list ids were encoded from before era left the key.
-- The dropped column comes first, so a conversion's pick is not a prefix of the old values.
CREATE TABLE node_legacy_keyed (
    id  integer PRIMARY KEY,
    era integer NOT NULL
);

-- A legacy key shape naming another table's column: the array holds film.film_id, a field of film,
-- beside this table's own film_id column, so the catalog records an attempt that failed, on
-- node_metadata_foreign's terms.
CREATE TABLE node_legacy_foreign (
    id      integer PRIMARY KEY,
    film_id integer
);

-- Single-key pair. `xlat_parent`'s node key is `pk_id`; `xlat_child.parent_alt_key` references the
-- unrelated unique column `alt_key`. Seeds give parent P1 two children and P2 one, so filtering by
-- a list of parent ids has an asymmetric expected result rather than "everything".
CREATE TABLE xlat_parent (
    pk_id   varchar(50) PRIMARY KEY,
    alt_key varchar(50) NOT NULL UNIQUE,
    name    varchar(50) NOT NULL
);

CREATE TABLE xlat_child (
    child_id       varchar(50) PRIMARY KEY,
    parent_alt_key varchar(50) NOT NULL REFERENCES xlat_parent(alt_key),
    note           varchar(50) NOT NULL
);

INSERT INTO xlat_parent (pk_id, alt_key, name) VALUES
    ('P1', 'AK-1', 'first parent'),
    ('P2', 'AK-2', 'second parent'),
    ('P3', 'AK-3', 'childless parent');

INSERT INTO xlat_child (child_id, parent_alt_key, note) VALUES
    ('C1', 'AK-1', 'first of P1'),
    ('C2', 'AK-1', 'second of P1'),
    ('C3', 'AK-2', 'only child of P2');

-- Composite twin. `xlat_comp_parent`'s node key is its PK (pk_a, pk_b); the child's FK targets a
-- *different* composite unique constraint (alt_a, alt_b). Two key slots make the correlated EXISTS
-- AND both FK columns and the decode produce a Row2, which the single-key pair cannot exercise.
-- Distinct from `nodeidfixture.reordered_pk_parent`, whose FK targets the same columns in a
-- different order: that is a permutation of a direct FK, not a translation.
CREATE TABLE xlat_comp_parent (
    pk_a  varchar(50) NOT NULL,
    pk_b  varchar(50) NOT NULL,
    alt_a varchar(50) NOT NULL,
    alt_b varchar(50) NOT NULL,
    name  varchar(50) NOT NULL,
    PRIMARY KEY (pk_a, pk_b),
    UNIQUE (alt_a, alt_b)
);

CREATE TABLE xlat_comp_child (
    child_id varchar(50) PRIMARY KEY,
    fk_a     varchar(50) NOT NULL,
    fk_b     varchar(50) NOT NULL,
    note     varchar(50) NOT NULL,
    FOREIGN KEY (fk_a, fk_b) REFERENCES xlat_comp_parent(alt_a, alt_b)
);

-- (A1,B2) is the decoy: it shares pk_a with (A1,B1) and pk_b with (A2,B2), and its alt key
-- (X1,Y2) likewise shares one column with each. A comparison that drops either column of either
-- key pair lets its child CC4 into a filter for one of the other two parents.
INSERT INTO xlat_comp_parent (pk_a, pk_b, alt_a, alt_b, name) VALUES
    ('A1', 'B1', 'X1', 'Y1', 'first composite parent'),
    ('A2', 'B2', 'X2', 'Y2', 'second composite parent'),
    ('A1', 'B2', 'X1', 'Y2', 'decoy composite parent');

INSERT INTO xlat_comp_child (child_id, fk_a, fk_b, note) VALUES
    ('CC1', 'X1', 'Y1', 'first of A1/B1'),
    ('CC2', 'X1', 'Y1', 'second of A1/B1'),
    ('CC3', 'X2', 'Y2', 'only child of A2/B2'),
    ('CC4', 'X1', 'Y2', 'only child of the decoy A1/B2');

-- A primary key that interleaves a node id with a plain column. `split_key_child`'s key is
-- (a, b, c), and its FK to `split_key_parent` covers (a, c), so a DELETE input keyed by a
-- SplitKeyParent node id plus a plain `b` binds the key in the order a, c, b, which is not the
-- key's own. Every key column is `integer`, so an echo that put a value in the wrong slot would
-- still compile; only decoding the echoed id catches it. No seed rows: the execution tests insert
-- and roll back their own.
CREATE TABLE split_key_parent (
    a integer NOT NULL,
    c integer NOT NULL,
    PRIMARY KEY (a, c)
);

CREATE TABLE split_key_child (
    a integer NOT NULL,
    b integer NOT NULL,
    c integer NOT NULL,
    PRIMARY KEY (a, b, c),
    FOREIGN KEY (a, c) REFERENCES split_key_parent (a, c)
);

-- A code table carrying node metadata with no node type over it in the execution schema:
-- `StudyLevel` is a @table type without `implements Node`, the shape of a federation stub whose
-- owning subgraph publishes the node. `level_interval` points at it twice through non-key foreign
-- keys (`level_interval_from_level_fkey`, `level_interval_to_level_fkey`), so a @nodeId leaf naming
-- `StudyLevel` decodes from the table's catalog metadata. Seeds give BA two intervals starting at
-- it and MA one, so a filter by level ids has an asymmetric expected result.
CREATE TABLE study_level (
    code varchar(10) PRIMARY KEY,
    name varchar(50) NOT NULL
);

CREATE TABLE level_interval (
    interval_id integer PRIMARY KEY,
    from_level  varchar(10) REFERENCES study_level(code),
    to_level    varchar(10) REFERENCES study_level(code)
);

INSERT INTO study_level (code, name) VALUES
    ('BA', 'bachelor'),
    ('MA', 'master'),
    ('PHD', 'doctorate');

INSERT INTO level_interval (interval_id, from_level, to_level) VALUES
    (1, 'BA', 'MA'),
    (2, 'BA', 'PHD'),
    (3, 'MA', 'PHD');

-- R300 routine fixture: the driving table-valued read function. A side-effect-free
-- PostgreSQL function with three TEXT IN parameters and RETURNS TABLE(...), the shape
-- @routine binds day-one. jOOQ generates this as a table-valued-function Table class in
-- the public-schema `tables` package (the .call(args) surface attached in FROM). The body
-- is deterministic (a fixed VALUES set, guarded on a non-null arg) so the execution-tier
-- test can assert exact rows come back with the IN params bound from GraphQL arguments.
CREATE OR REPLACE FUNCTION public.tilganger_for_feidebruker_med_fs_fiktivt_fnr(
    p_env        TEXT,
    p_service_id TEXT,
    p_feide_id   TEXT
) RETURNS TABLE(organisasjonskode INTEGER, rollekode TEXT)
LANGUAGE sql STABLE
AS $$
    SELECT t.organisasjonskode, t.rollekode
    FROM (VALUES (184, 'admin'), (185, 'user')) AS t(organisasjonskode, rollekode)
    WHERE p_feide_id IS NOT NULL
$$;

-- R435 routine fixture: the correlated table-valued read function backing a child-positioned
-- @routine (the films_for_actor(actor_id) shape named in the spec). p_actor_id is fed from the
-- parent row's actor_id column, p_min_length from a GraphQL argument, both named in argMapping;
-- the mixed call exercises the generated Field-overload surface. Reads the real
-- film / film_actor seed rows so the execution test asserts per-parent correlation under the
-- inline multiset emit.
CREATE OR REPLACE FUNCTION public.films_for_actor(
    p_actor_id   INTEGER,
    p_min_length INTEGER
) RETURNS TABLE(film_id INTEGER, title TEXT)
LANGUAGE sql STABLE
AS $$
    SELECT f.film_id, f.title
    FROM film f
    JOIN film_actor fa ON fa.film_id = f.film_id
    WHERE fa.actor_id = p_actor_id
      AND f.length >= p_min_length
    ORDER BY f.film_id
$$;

-- The NULL-tolerant twin of films_for_actor, backing the optional-@nodeId-filter fixtures: a
-- null p_actor_id means "every actor" rather than "no rows", which is the contract a routine
-- parameter fed from an omitted @nodeId is handed. Deliberately a second function rather than a
-- widening of films_for_actor: that one is bound at the correlated child position with p_actor_id
-- fed from the parent row's actor_id column, and returning every film for a null parent column
-- would give Actor.films a meaning it never asked for. The name states the NULL contract.
CREATE OR REPLACE FUNCTION public.films_for_actor_or_all(
    p_actor_id   INTEGER,
    p_min_length INTEGER
) RETURNS TABLE(film_id INTEGER, title TEXT)
LANGUAGE sql STABLE
AS $$
    SELECT DISTINCT f.film_id, f.title
    FROM film f
    LEFT JOIN film_actor fa ON fa.film_id = f.film_id
    WHERE (p_actor_id IS NULL OR fa.actor_id = p_actor_id)
      AND f.length >= p_min_length
    ORDER BY f.film_id
$$;

-- The films of one rating: a read function taking the mpaa_rating enum, which jOOQ binds as its
-- generated MpaaRating class, so a GraphQL enum argument reaches it as that class's constant.
CREATE OR REPLACE FUNCTION public.films_rated(
    p_rating mpaa_rating
) RETURNS TABLE(film_id INTEGER, title TEXT)
LANGUAGE sql STABLE
AS $$
    SELECT f.film_id, f.title
    FROM film f
    WHERE f.rating = p_rating
    ORDER BY f.film_id
$$;

-- The films of the ids an array lists: a read function taking an array, which a GraphQL list
-- argument is copied into.
CREATE OR REPLACE FUNCTION public.films_by_ids(
    p_film_ids INTEGER[]
) RETURNS TABLE(film_id INTEGER, title TEXT)
LANGUAGE sql STABLE
AS $$
    SELECT f.film_id, f.title
    FROM film f
    WHERE f.film_id = ANY(p_film_ids)
    ORDER BY f.film_id
$$;

-- The films of any of several ratings: a read function taking an array of the mpaa_rating enum.
CREATE OR REPLACE FUNCTION public.films_rated_any(
    p_ratings mpaa_rating[]
) RETURNS TABLE(film_id INTEGER, title TEXT)
LANGUAGE sql STABLE
AS $$
    SELECT f.film_id, f.title
    FROM film f
    WHERE f.rating = ANY(p_ratings)
    ORDER BY f.film_id
$$;

-- R451 routine fixture: the VOLATILE set-returning write function backing @routine on a
-- Mutation field (the routine call IS the write and commits before the follow-up query).
-- Inserts a rental row and returns its generated key as a one-row table, the shape the
-- write fetcher's step 1 captures inside the per-field transaction; the chained
-- @reference hop then re-reads the committed row from the rental table post-commit.
-- staff_id is pinned to the seeded Mike (staff_id 1) so the call needs only the two
-- domain-meaningful IN parameters.
CREATE OR REPLACE FUNCTION public.rent_film(
    p_inventory_id INTEGER,
    p_customer_id  INTEGER
) RETURNS TABLE(rental_id INTEGER)
LANGUAGE sql VOLATILE
AS $$
    INSERT INTO rental (rental_date, inventory_id, customer_id, staff_id)
    VALUES (now(), p_inventory_id, p_customer_id, 1)
    RETURNING rental.rental_id
$$;

-- Routine-write fixture: two rentals in one call, so a payload whose data field is a list
-- re-reads more than one captured key.
CREATE OR REPLACE FUNCTION public.rent_films(
    p_first_inventory_id  INTEGER,
    p_second_inventory_id INTEGER,
    p_customer_id         INTEGER
) RETURNS TABLE(rental_id INTEGER)
LANGUAGE sql VOLATILE
AS $$
    INSERT INTO rental (rental_date, inventory_id, customer_id, staff_id)
    SELECT now(), i, p_customer_id, 1
    FROM unnest(ARRAY[p_first_inventory_id, p_second_inventory_id]) AS i
    RETURNING rental.rental_id
$$;

-- Routine-write fixture: rent_films delivering its two rentals newest first, so a field answering the
-- rows in the order the routine delivers them answers them by descending rental id, where reading
-- the written rentals back by key alone would answer them ascending.
CREATE OR REPLACE FUNCTION public.rent_films_reversed(
    p_first_inventory_id  INTEGER,
    p_second_inventory_id INTEGER,
    p_customer_id         INTEGER
) RETURNS TABLE(rental_id INTEGER)
LANGUAGE sql VOLATILE
AS $$
    WITH written AS (
        INSERT INTO rental (rental_date, inventory_id, customer_id, staff_id)
        SELECT now(), i, p_customer_id, 1
        FROM unnest(ARRAY[p_first_inventory_id, p_second_inventory_id]) AS i
        RETURNING rental.rental_id
    )
    SELECT written.rental_id FROM written ORDER BY written.rental_id DESC
$$;

-- Routine-write fixture: one rental per element of an array of inventory ids, each returned with the
-- element's index in the array, so a caller can read the rentals back in the order it asked for
-- them. Delivers them last index first, so only an order stated on input_index keeps the input's.
CREATE OR REPLACE FUNCTION public.rent_films_in_order(
    p_inventory_ids INTEGER[],
    p_customer_id   INTEGER
) RETURNS TABLE(rental_id INTEGER, input_index INTEGER)
LANGUAGE sql VOLATILE
AS $$
    WITH input AS (
        SELECT element.inventory_id, element.idx
        FROM unnest(p_inventory_ids) WITH ORDINALITY AS element(inventory_id, idx)
    ), written AS (
        INSERT INTO rental (rental_date, inventory_id, customer_id, staff_id)
        SELECT now(), input.inventory_id, p_customer_id, 1
        FROM input
        RETURNING rental.rental_id, rental.inventory_id
    )
    SELECT written.rental_id, CAST(input.idx AS INTEGER)
    FROM written
    JOIN input ON input.inventory_id = written.inventory_id
    ORDER BY input.idx DESC
$$;

-- Routine-write fixture: rents the copy only where the inventory holds it, so an unknown inventory id
-- writes nothing and the routine returns no row, rather than failing on the foreign key.
CREATE OR REPLACE FUNCTION public.rent_film_when_stocked(
    p_inventory_id INTEGER,
    p_customer_id  INTEGER
) RETURNS TABLE(rental_id INTEGER)
LANGUAGE sql VOLATILE
AS $$
    INSERT INTO rental (rental_date, inventory_id, customer_id, staff_id)
    SELECT now(), inventory.inventory_id, p_customer_id, 1
    FROM inventory
    WHERE inventory.inventory_id = p_inventory_id
    RETURNING rental.rental_id
$$;

-- Routine-write fixture: rents the lowest-numbered copy of a film. Takes a film and a customer,
-- two integer keys a caller can swap without a type error, so a binding that hands either
-- parameter the other's key writes a visibly wrong rental.
CREATE OR REPLACE FUNCTION public.rent_film_copy(
    p_film_id     INTEGER,
    p_customer_id INTEGER
) RETURNS TABLE(rental_id INTEGER)
LANGUAGE sql VOLATILE
AS $$
    INSERT INTO rental (rental_date, inventory_id, customer_id, staff_id)
    SELECT now(), min(inventory.inventory_id), p_customer_id, 1
    FROM inventory
    WHERE inventory.film_id = p_film_id
    RETURNING rental.rental_id
$$;

-- Routine-write fixture on a global table: film_endorsement has no film_id column, so under the
-- multi-tenant fixture's film_id tenant column this write is untenanted.
CREATE OR REPLACE FUNCTION public.endorse_film(
    p_endorsed_film INTEGER,
    p_note          TEXT
) RETURNS TABLE(endorsement_id INTEGER)
LANGUAGE sql VOLATILE
AS $$
    INSERT INTO film_endorsement (endorsed_film, note)
    VALUES (p_endorsed_film, p_note)
    RETURNING film_endorsement.endorsement_id
$$;

-- Routine-write fixture for a generated scalar taken by its components: the endorsement's note
-- records the four text values a path's components hand over, joined by bars, a null shown as
-- <null>, so a test reads back what the function received.
CREATE OR REPLACE FUNCTION public.endorse_film_along_path(
    p_endorsed_film INTEGER,
    p_text          TEXT,
    p_start         TEXT,
    p_path          TEXT,
    p_end           TEXT
) RETURNS TABLE(endorsement_id INTEGER)
LANGUAGE sql VOLATILE
AS $$
    INSERT INTO film_endorsement (endorsed_film, note)
    VALUES (p_endorsed_film, coalesce(p_text, '<null>') || '|' || coalesce(p_start, '<null>') || '|'
                             || coalesce(p_path, '<null>') || '|' || coalesce(p_end, '<null>'))
    RETURNING film_endorsement.endorsement_id
$$;

-- Routine-read fixture for a generated scalar taken by its components at a query root: one row whose
-- note records the four text values a path's components hand over, joined by bars, a null shown as
-- <null>, as endorse_film_along_path writes them, so a test reads back what the function received.
CREATE OR REPLACE FUNCTION public.note_along_path(
    p_text  TEXT,
    p_start TEXT,
    p_path  TEXT,
    p_end   TEXT
) RETURNS TABLE(note TEXT)
LANGUAGE sql STABLE
AS $$
    SELECT coalesce(p_text, '<null>') || '|' || coalesce(p_start, '<null>') || '|'
           || coalesce(p_path, '<null>') || '|' || coalesce(p_end, '<null>')
$$;

-- R451 routine fixture: a scalar (non-table-valued) function pinning JooqCatalog's
-- exists-but-not-table-valued resolution arm. jOOQ places it in the generated `routines`
-- package (not `tables`), so @routine naming it must land the typed Deferred routed off
-- RoutineResolution.NonTableValuedRoutine rather than the absent-name rejection a typo gets.
CREATE OR REPLACE FUNCTION public.rental_count_for_customer(
    p_customer_id INTEGER
) RETURNS INTEGER
LANGUAGE sql STABLE
AS $$
    SELECT count(*)::int FROM rental WHERE customer_id = p_customer_id
$$;

-- Session-identity fixture: a composite claims payload, a composite session handle, and a
-- connect/disconnect routine pair. jOOQ codegen turns each routine into a static executing
-- method on the generated Routines class (Configuration first, typed UDT record parameters),
-- which the example's session callbacks call directly. The connect mounts
-- app.user_id (session-scoped, so it survives later transaction settles and is overwritten
-- wholesale by the next mount) and returns the handle a $session-bound service parameter
-- reads back; the disconnect clears to the empty string, which the RLS policies below treat
-- as no identity. A 'reject-me' principal raises, for the fail-closed eviction proof.
CREATE TYPE public.session_claims AS (
    sub    TEXT,
    tenant TEXT
);

CREATE TYPE public.session_handle AS (
    principal  TEXT,
    session_no INTEGER
);

CREATE SEQUENCE public.session_handle_seq;

CREATE OR REPLACE FUNCTION public.session_connect(
    p_claims public.session_claims
) RETURNS public.session_handle
LANGUAGE plpgsql VOLATILE
AS $$
DECLARE
    h public.session_handle;
BEGIN
    IF (p_claims).sub = 'reject-me' THEN
        RAISE EXCEPTION 'unentitled principal: %', (p_claims).sub;
    END IF;
    PERFORM set_config('app.user_id', coalesce((p_claims).sub, ''), false);
    h.principal  := (p_claims).sub;
    h.session_no := nextval('public.session_handle_seq');
    RETURN h;
END;
$$;

CREATE OR REPLACE FUNCTION public.session_disconnect(
    p_handle public.session_handle
) RETURNS void
LANGUAGE plpgsql VOLATILE
AS $$
BEGIN
    PERFORM set_config('app.user_id', '', false);
END;
$$;

-- Routine-carrier RLS fixture: a table whose read policy is keyed on the mounted
-- app.user_id identity, written by a SECURITY DEFINER routine. The definer (this script's
-- superuser owner) bypasses the policy, so the write always succeeds; a caller whose mounted
-- identity does not match the fresh row's owner then commits a row it cannot read back —
-- the post-commit re-read legitimately returns nothing while the errors channel stays empty.
-- RLS is ENABLEd but deliberately not FORCEd: the owner bypass is what lets the definer
-- insert rows for arbitrary owners. The table and routine live here (not in a test's
-- @BeforeAll) so jOOQ codegen puts them in the catalog and @table / @routine can resolve
-- them; the non-superuser probe role and its grants are per-test concerns.
CREATE TABLE public.secure_note (
    note_id  SERIAL PRIMARY KEY,
    owner_id TEXT NOT NULL,
    note     TEXT NOT NULL
);

CREATE OR REPLACE FUNCTION public.create_secure_note(
    p_owner TEXT,
    p_note  TEXT
) RETURNS TABLE(note_id INTEGER)
LANGUAGE sql VOLATILE SECURITY DEFINER
AS $$
    INSERT INTO secure_note (owner_id, note)
    VALUES (p_owner, p_note)
    RETURNING secure_note.note_id
$$;

ALTER TABLE public.secure_note ENABLE ROW LEVEL SECURITY;
CREATE POLICY secure_note_owner ON public.secure_note
    USING (owner_id = nullif(current_setting('app.user_id', true), ''))
    WITH CHECK (owner_id = nullif(current_setting('app.user_id', true), ''));

-- Voucher fixture: one subgraph vouches, another grants through row-level security. The accepting
-- side's results are owned by a person and read under a policy testing the owner's membership in the
-- set of owners a vouched connection's source sets (app.vouched_owners, a text array); a result's
-- details are read under a policy that admits the details of a result the reader may see. The issuing
-- side's applications reference results by id and owner,
-- with no policy: its own rules are its reads. RLS is ENABLEd, not FORCEd, so the owner of these tables
-- bypasses it; the execution tests read the accepting side through a role of their own.
CREATE TABLE public.vouched_application (
    application_id INTEGER PRIMARY KEY,
    caseworker     TEXT NOT NULL
);

CREATE TABLE public.vouched_application_result (
    application_id INTEGER NOT NULL REFERENCES public.vouched_application (application_id),
    result_id      INTEGER NOT NULL,
    owner_id       TEXT NOT NULL,
    PRIMARY KEY (application_id, result_id)
);

CREATE TABLE public.vouched_result (
    result_id INTEGER PRIMARY KEY,
    owner_id  TEXT NOT NULL,
    grade     INTEGER NOT NULL
);

CREATE TABLE public.vouched_result_detail (
    detail_id INTEGER PRIMARY KEY,
    result_id INTEGER NOT NULL REFERENCES public.vouched_result (result_id),
    subject   TEXT NOT NULL
);

INSERT INTO public.vouched_application (application_id, caseworker) VALUES (1, 'alice'), (2, 'alice');
INSERT INTO public.vouched_application_result (application_id, result_id, owner_id) VALUES
    (1, 1, 'olivia'), (1, 2, 'olivia'), (2, 3, 'peter');
INSERT INTO public.vouched_result (result_id, owner_id, grade) VALUES
    (1, 'olivia', 5), (2, 'olivia', 4), (3, 'peter', 6), (4, 'olivia', 3), (5, 'quinn', 2);
INSERT INTO public.vouched_result_detail (detail_id, result_id, subject) VALUES
    (1, 1, 'math'), (2, 1, 'norwegian'), (3, 2, 'english'), (4, 3, 'math'), (5, 4, 'history'), (6, 5, 'art');

-- Membership is tested as IN over the unnested setting, which the planner runs as a hashed subplan: the
-- set is parsed once per statement and each row is one hash probe, so a thousand owners cost what one
-- does. An unset or empty setting is the empty set, admitting nothing.
ALTER TABLE public.vouched_result ENABLE ROW LEVEL SECURITY;
CREATE POLICY vouched_result_owner ON public.vouched_result
    USING (owner_id IN (SELECT unnest(coalesce(nullif(current_setting('app.vouched_owners', true), ''), '{}')::text[])));
ALTER TABLE public.vouched_result_detail ENABLE ROW LEVEL SECURITY;
CREATE POLICY vouched_result_detail_result ON public.vouched_result_detail
    USING (EXISTS (SELECT 1 FROM public.vouched_result r
                    WHERE r.result_id = vouched_result_detail.result_id));

-- The accepting fixture's second kind of item under a result, beside its details, so a field below a
-- vouched result can return either through one interface; admitted by the same policy as a detail.
CREATE TABLE public.vouched_result_note (
    note_id   INTEGER PRIMARY KEY,
    result_id INTEGER NOT NULL REFERENCES public.vouched_result (result_id),
    subject   TEXT NOT NULL
);
INSERT INTO public.vouched_result_note (note_id, result_id, subject) VALUES
    (1, 1, 'late'), (2, 3, 'excused');
ALTER TABLE public.vouched_result_note ENABLE ROW LEVEL SECURITY;
CREATE POLICY vouched_result_note_result ON public.vouched_result_note
    USING (EXISTS (SELECT 1 FROM public.vouched_result r
                    WHERE r.result_id = vouched_result_note.result_id));

-- The field marker's fixture: a report read on the reader's own connection, with no policy, whose
-- entries are read under the owner policy of a vouched result, so only a field reading the entries with
-- a voucher for the report's owner sees them.
CREATE TABLE public.vouched_report (
    report_id INTEGER PRIMARY KEY,
    owner_id  TEXT NOT NULL,
    title     TEXT NOT NULL
);

CREATE TABLE public.vouched_report_entry (
    entry_id  INTEGER PRIMARY KEY,
    report_id INTEGER NOT NULL REFERENCES public.vouched_report (report_id),
    owner_id  TEXT NOT NULL,
    line      TEXT NOT NULL
);

INSERT INTO public.vouched_report (report_id, owner_id, title) VALUES
    (1, 'olivia', 'spring'), (2, 'peter', 'autumn'), (3, 'olivia', 'summer');
INSERT INTO public.vouched_report_entry (entry_id, report_id, owner_id, line) VALUES
    (1, 1, 'olivia', 'passed math'), (2, 1, 'olivia', 'passed english'), (3, 2, 'peter', 'passed art'),
    (4, 3, 'olivia', 'passed history');

ALTER TABLE public.vouched_report_entry ENABLE ROW LEVEL SECURITY;
CREATE POLICY vouched_report_entry_owner ON public.vouched_report_entry
    USING (owner_id IN (SELECT unnest(coalesce(nullif(current_setting('app.vouched_owners', true), ''), '{}')::text[])));

-- The per-entity voucher's fixture: a case vouched for by its own id, so a list of cases presents one
-- vouched-for value per row, and the events below a case. Both are read under a policy testing the
-- case id's membership in the set of case ids the vouched connection's source sets
-- (app.vouched_cases, an integer array). ENABLEd, not FORCEd: the execution test reads as a role of its own.
CREATE TABLE public.vouched_case (
    case_id INTEGER PRIMARY KEY,
    title   TEXT NOT NULL
);

CREATE TABLE public.vouched_case_event (
    event_id INTEGER PRIMARY KEY,
    case_id  INTEGER NOT NULL REFERENCES public.vouched_case (case_id),
    what     TEXT NOT NULL
);

INSERT INTO public.vouched_case (case_id, title) VALUES (1, 'admission'), (2, 'appeal'), (3, 'transfer');
INSERT INTO public.vouched_case_event (event_id, case_id, what) VALUES
    (1, 1, 'admission opened'), (2, 1, 'admission decided'), (3, 2, 'appeal opened'), (4, 3, 'transfer opened');

ALTER TABLE public.vouched_case ENABLE ROW LEVEL SECURITY;
CREATE POLICY vouched_case_vouched ON public.vouched_case
    USING (case_id IN (SELECT unnest(coalesce(nullif(current_setting('app.vouched_cases', true), ''), '{}')::int[])));
ALTER TABLE public.vouched_case_event ENABLE ROW LEVEL SECURITY;
CREATE POLICY vouched_case_event_vouched ON public.vouched_case_event
    USING (case_id IN (SELECT unnest(coalesce(nullif(current_setting('app.vouched_cases', true), ''), '{}')::int[])));

-- A second accepting type of another shape in the accepting fixture, beside the results: an applicant,
-- vouched for by its own integer id, read under a policy testing the id's membership in the set of
-- applicant ids its own vouched connection's source sets (app.vouched_applicants, an integer array).
-- Its set is never the results' set: a connection mounted for one accepting type's values admits
-- nothing of the other's. ENABLEd, not FORCEd: the execution test reads as a role of its own.
CREATE TABLE public.vouched_applicant (
    applicant_id INTEGER PRIMARY KEY,
    name         TEXT NOT NULL
);

INSERT INTO public.vouched_applicant (applicant_id, name) VALUES (1, 'olivia'), (2, 'peter'), (3, 'quinn');

ALTER TABLE public.vouched_applicant ENABLE ROW LEVEL SECURITY;
CREATE POLICY vouched_applicant_vouched ON public.vouched_applicant
    USING (applicant_id IN (SELECT unnest(coalesce(nullif(current_setting('app.vouched_applicants', true), ''), '{}')::int[])));

-- A voucher with two vouched-for fields, the organisation and the person, one of which is also a field of
-- the entity's key (org_id, case_id), which the representation carries whole. The policy tests the row's (org, person) pair against the set the
-- source writes as a JSON array of objects (app.vouched_pairs), which keeps each voucher's pair whole.
CREATE TABLE public.vouched_enrolment (
    org_id    INTEGER NOT NULL,
    case_id   INTEGER NOT NULL,
    person_id INTEGER NOT NULL,
    status    TEXT NOT NULL,
    PRIMARY KEY (org_id, case_id)
);

INSERT INTO public.vouched_enrolment (org_id, case_id, person_id, status) VALUES
    (10, 1, 100, 'admitted'), (10, 2, 200, 'waiting'), (20, 1, 100, 'declined');

ALTER TABLE public.vouched_enrolment ENABLE ROW LEVEL SECURITY;
CREATE POLICY vouched_enrolment_pair ON public.vouched_enrolment
    USING ((org_id, person_id) IN (SELECT v.org, v.person
                                     FROM jsonb_to_recordset(coalesce(nullif(current_setting('app.vouched_pairs', true), ''), '[]')::jsonb)
                                          AS v(org int, person int)));

-- R328 fixture: self-FK @nodeId reference on a Graphitron-owned DML input — the neutral
-- `email` / `mailbox` form of the CAMPUS self-FK case. `email` has a composite PK
-- (mailbox_id, message_no). Two foreign keys share the `mailbox_id` child column:
--   * cross-table  `email.mailbox_id -> mailbox(mailbox_id)`        (admitted since R189)
--   * self-FK      `email_in_reply_to_fk (mailbox_id, in_reply_to_no)
--                       -> email(mailbox_id, message_no)`          (this item)
-- An INSERT input that writes mailbox_id via a cross-table @nodeId(typeName:"Mailbox") AND
-- via a self-FK @nodeId(typeName:"Email") @reference exercises R322's per-column dedup +
-- value-agreement on the shared mailbox_id (a reply lives in its parent's mailbox, so the two
-- writers must agree). MATCH SIMPLE means a NULL in_reply_to_no skips the self-FK check, so a
-- root email needs no parent. Seeds one mailbox + one root email per owner so inserted replies
-- satisfy both FKs; the execution test inserts replies with distinct message_no and cleans up.
CREATE TABLE mailbox (
    mailbox_id int PRIMARY KEY,
    owner_name varchar(50)
);

CREATE TABLE email (
    mailbox_id     int NOT NULL REFERENCES mailbox(mailbox_id),
    message_no     int NOT NULL,
    in_reply_to_no int,
    subject        varchar(100),
    PRIMARY KEY (mailbox_id, message_no),
    CONSTRAINT email_in_reply_to_fk
        FOREIGN KEY (mailbox_id, in_reply_to_no)
        REFERENCES email (mailbox_id, message_no)
);

INSERT INTO mailbox (mailbox_id, owner_name) VALUES (5, 'alice'), (9, 'bob');
INSERT INTO email (mailbox_id, message_no, in_reply_to_no, subject) VALUES
    (5, 1, NULL, 'root-in-5'),
    (9, 1, NULL, 'root-in-9');

-- Routine-write fixture whose result key spans two columns: email's whole primary key
-- (mailbox_id, message_no), so the re-read is keyed by a composite captured key.
CREATE OR REPLACE FUNCTION public.post_email(
    p_mailbox_id INTEGER,
    p_message_no INTEGER,
    p_subject    TEXT
) RETURNS TABLE(mailbox_id INTEGER, message_no INTEGER)
LANGUAGE sql VOLATILE
AS $$
    INSERT INTO email (mailbox_id, message_no, subject)
    VALUES (p_mailbox_id, p_message_no, p_subject)
    RETURNING email.mailbox_id, email.message_no
$$;

-- ===========================
-- Straddling cross-table @nodeId reference fixture
-- ===========================
--
-- The neutral form of a consumer shape found migrating from Graphitron 9: a table whose primary key
-- and whose foreign key to another table share a qualifying column. catalogue_item's PK is
-- (tenant_id, item_no); its FK to catalogue is (tenant_id, catalog_code), because a catalogue code
-- is only unique within a tenant and an item's catalogue must belong to the item's own tenant.
--
-- An UPDATE input carrying `id: ID!` (the item's own global id, covering the PK) plus
-- `catalogueId: ID! @nodeId(typeName: "Catalogue")` therefore has one input field whose lifted
-- columns fall on both sides of the WHERE/SET boundary: tenant_id is already in the WHERE, and
-- catalog_code is not. The wanted statement re-points the item within its tenant:
--   UPDATE catalogue_item SET catalog_code = ? WHERE tenant_id = ? AND item_no = ?
-- with the two tenant_id values agreement-checked before anything is written.
--
-- The pair is deliberately hostile to positional slot inference. The Catalogue decode record is
-- (tenant_id, catalog_code), so the straddler's single SET column sits at the SECOND decode slot; a
-- reader recovering the slot from the column's position in the one-element SET partition would emit
-- value1() and write the decoded tenant id into catalog_code. Reversing the constraint's column
-- order would move the hazard to the other column, which is the point: the slot has to be carried.
--
-- Two tenants with two catalogues each, so a cross-tenant re-point is expressible and must fail.
CREATE TABLE catalogue (
    tenant_id      int NOT NULL,
    catalog_code   varchar(20) NOT NULL,
    catalogue_name varchar(100),
    PRIMARY KEY (tenant_id, catalog_code)
);

-- The sibling optional reference on the same table, and the clearing half of the fixture.
-- catalogue_item.catalog_code is NOT NULL, so nothing on that reference can exercise an admitted
-- clear; catalogue_shelf is the same straddle over the same tenant column with a nullable out-of-key
-- half. A shelf is where an item physically sits and most items have none, which is the ordinary
-- shape of an optional reference: NULL is the live encoding of "no shelf" rather than a defect.
--
-- Clearing it writes NULL into shelf_code and leaves tenant_id exactly where the predicate put it,
-- so the foreign key tuple is half-null. Under PostgreSQL's default MATCH SIMPLE a half-null tuple
-- imposes no referential obligation at all, which is what makes the cleared reference an absent one
-- rather than a dangling one; the execution tier asserts that by reading the row back.
CREATE TABLE catalogue_shelf (
    tenant_id  int NOT NULL,
    shelf_code varchar(20) NOT NULL,
    shelf_name varchar(100),
    PRIMARY KEY (tenant_id, shelf_code)
);

CREATE TABLE catalogue_item (
    tenant_id    int NOT NULL,
    item_no      int NOT NULL,
    catalog_code varchar(20) NOT NULL,
    shelf_code   varchar(20),
    item_name    varchar(100),
    PRIMARY KEY (tenant_id, item_no),
    CONSTRAINT catalogue_item_catalogue_fk
        FOREIGN KEY (tenant_id, catalog_code)
        REFERENCES catalogue (tenant_id, catalog_code),
    CONSTRAINT catalogue_item_shelf_fk
        FOREIGN KEY (tenant_id, shelf_code)
        REFERENCES catalogue_shelf (tenant_id, shelf_code)
);

INSERT INTO catalogue (tenant_id, catalog_code, catalogue_name) VALUES
    (1, 'BOOKS', 'Books, tenant 1'),
    (1, 'MEDIA', 'Media, tenant 1'),
    (2, 'BOOKS', 'Books, tenant 2'),
    (2, 'TOOLS', 'Tools, tenant 2');

-- Two shelves per tenant, so a cross-tenant re-point is expressible on this reference too.
INSERT INTO catalogue_shelf (tenant_id, shelf_code, shelf_name) VALUES
    (1, 'A1', 'Aisle 1, tenant 1'),
    (1, 'B2', 'Aisle 2, tenant 1'),
    (2, 'A1', 'Aisle 1, tenant 2'),
    (2, 'C3', 'Aisle 3, tenant 2');

INSERT INTO catalogue_item (tenant_id, item_no, catalog_code, shelf_code, item_name) VALUES
    (1, 1, 'BOOKS', 'A1', 'tenant-1 item-1'),
    (1, 2, 'MEDIA', NULL, 'tenant-1 item-2'),
    (2, 1, 'BOOKS', 'A1', 'tenant-2 item-1'),
    (2, 2, 'TOOLS', NULL, 'tenant-2 item-2');

-- ===========================
-- R413 converter-domain fixture
-- ===========================
--
-- Mirrors the utdanningsregisteret shape that exposed R413: a numeric domain over BIGINT whose
-- jOOQ column carries a Converter<Long, String> (registered via <forcedTypes> on the public-schema
-- codegen execution; converter class OrgCodeStringConverter in graphitron-fixtures-codegen). A
-- parent/child pair keyed on the domain lets the execution tier prove the DataLoader parent-input
-- VALUES cells bind through the Converter: an untyped bind renders the converted user type
-- (character varying), and PostgreSQL has no <bigint domain> = varchar operator, so the pre-R413
-- correlation JOIN failed with "operator does not exist: org_code_domain = character varying".
CREATE DOMAIN org_code_domain AS bigint;

CREATE TABLE converter_org (
    org_code  org_code_domain PRIMARY KEY,
    org_name  varchar(50) NOT NULL
);

CREATE TABLE converter_campus (
    campus_id    serial      PRIMARY KEY,
    campus_name  varchar(50) NOT NULL,
    org_code     org_code_domain NOT NULL REFERENCES converter_org(org_code)
);

-- converter_org's key without the converter: a plain bigint, generated as Field<Long>, where
-- converter_org.org_code is the same bigint generated as Field<String>. Two keys the database
-- exchanges as one type and jOOQ binds as two, which a union over the two tables cannot read
-- through one key column.
CREATE TABLE plain_org (
    org_code  bigint      PRIMARY KEY,
    org_name  varchar(50) NOT NULL
);

INSERT INTO converter_org (org_code, org_name) VALUES (186, 'UiT'), (1120, 'NTNU');
INSERT INTO converter_campus (campus_id, campus_name, org_code) VALUES
    (1, 'Tromsø',    186),
    (2, 'Trondheim', 1120),
    (3, 'Gjøvik',    1120);

-- A second table carrying the converter-backed org_code, keyed on a plain serial: a union over it
-- and converter_campus ordered by org_code pages on an order slot whose value binds through the
-- converter, not on a converter-backed primary key. The seed interleaves with converter_campus by
-- org_code. campus_count is bigint where plain_org_site's is int, a same-named pair a union
-- ordering rejects on type.
CREATE TABLE converter_site (
    site_id      serial      PRIMARY KEY,
    site_name    varchar(50) NOT NULL,
    org_code     org_code_domain NOT NULL REFERENCES converter_org(org_code),
    campus_count bigint      NOT NULL DEFAULT 0
);
INSERT INTO converter_site (site_id, site_name, org_code, campus_count) VALUES
    (1, 'Narvik',  186, 1),
    (2, 'Ålesund', 1120, 2);

-- The same column names as converter_site with other types: org_code a plain varchar (the one
-- column a class-only comparison would call equal to the converted org_code, both binding String)
-- and campus_count an int. Only the classifier's union-ordering agreement rule reads it.
CREATE TABLE plain_org_site (
    site_id      serial      PRIMARY KEY,
    org_code     varchar(20) NOT NULL,
    campus_count int         NOT NULL DEFAULT 0
);

-- A client-side computed sort column on two union participants. display_name is a stored column
-- here, but the fixture catalog types it with a client-side generator (DisplayNameGenerator,
-- family_name || ', ' || given_name), the shape of a consumer's computed column, so a union
-- ordered by it declares its order slot from a DataType carrying that generator. The open-source
-- runtime never runs the generator, so the stored value, seeded to what the generator computes,
-- is what sorts. The seed interleaves the two tables and differs from key order.
CREATE TABLE display_name_person (
    person_id    serial      PRIMARY KEY,
    given_name   varchar(50) NOT NULL,
    family_name  varchar(50) NOT NULL,
    display_name varchar(50) NOT NULL
);
INSERT INTO display_name_person (person_id, given_name, family_name, display_name) VALUES
    (1, 'Anna', 'Vik',  'Vik, Anna'),
    (2, 'Ola',  'Berg', 'Berg, Ola'),
    (3, 'Kari', 'Lie',  'Lie, Kari');

CREATE TABLE display_name_account (
    account_id   serial      PRIMARY KEY,
    given_name   varchar(50) NOT NULL,
    family_name  varchar(50) NOT NULL,
    display_name varchar(50) NOT NULL
);
INSERT INTO display_name_account (account_id, given_name, family_name, display_name) VALUES
    (1, 'Per', 'Dahl', 'Dahl, Per'),
    (2, 'Liv', 'Aas',  'Aas, Liv');

-- Tenant column behind a converter, the sis shape: owner_org is the org_code_domain the
-- type-selected forcedType maps to java.lang.String through OrgCodeStringConverter, so a client's
-- "0186" binds as 186 and reads back as "186". The converted-tenant fixture in
-- graphitron-sakila-example routes on <tenantColumn>owner_org</tenantColumn>, proving the router
-- compares tenant keys by the database value rather than the Java spelling. issuer_org is the
-- same domain, paired with plain_org_permit below for the tenant column type agreement check.
-- Neither column name appears on any other table.
CREATE TABLE org_site (
    site_id     serial          PRIMARY KEY,
    owner_org   org_code_domain NOT NULL,
    issuer_org  org_code_domain,
    site_name   varchar(50)     NOT NULL
);
INSERT INTO org_site (site_id, owner_org, issuer_org, site_name) VALUES
    (1, 186,  186,  'Tromsø main'),
    (2, 186,  NULL, 'Tromsø annex'),
    (3, 1120, 1120, 'Trondheim main');

-- issuer_org as a plain varchar: it binds String like org_site.issuer_org, but over a database
-- value of another type, so the two would canonicalise "0186" differently. Only the tenant-scope
-- classifier's agreement check reads it.
CREATE TABLE plain_org_permit (
    permit_id   serial      PRIMARY KEY,
    issuer_org  varchar(20)
);

-- Composite primary key whose first column is converter-backed: org_code is the org_code_domain
-- the type-selected forcedType maps to java.lang.String via OrgCodeStringConverter, so a decoded
-- (org_code, term_no) key is a Row2<String, Integer> over a (bigint domain, integer) pair. The
-- row-value shapes of the generated filter rail, `DSL.row(c1, c2).eq(row)` and
-- `DSL.row(c1, c2).in(rows)`, have no other fixture to run against: converter_campus is keyed on a
-- plain serial and diverged_child_label on label_code alone. Exercised through the
-- ConverterCampusTerm @nodeId roots in the example schema, whose single-column siblings over
-- converter_campus.org_code cover the scalar eq / in shapes.
CREATE TABLE converter_campus_term (
    org_code   org_code_domain NOT NULL REFERENCES converter_org(org_code),
    term_no    integer         NOT NULL,
    term_name  varchar(50)     NOT NULL,
    PRIMARY KEY (org_code, term_no)
);

INSERT INTO converter_campus_term (org_code, term_no, term_name) VALUES
    (186,  1, 'Autumn UiT'),
    (1120, 1, 'Autumn NTNU'),
    (1120, 2, 'Spring NTNU');

-- Composite primary key whose second column is a converter-backed timestamp, the sis shape of a
-- national-id-number change keyed on (person, when the change was made). changed_at is the
-- change_instant_domain the type-selected forcedType maps to java.time.LocalDateTime through
-- UtcLocalDateTimeConverter, so a node id writes the key's time as LocalDateTime text, which the
-- database type (timestamptz, read as OffsetDateTime) does not parse. Two rows for one person on
-- one day, at 00:00 and 02:24, so an id that decodes to the wrong time names the other row.
-- Exercised through the ConverterIdChange node type in the example schema.
CREATE DOMAIN change_instant_domain AS timestamptz;

CREATE TABLE converter_id_change (
    person_id   integer               NOT NULL,
    changed_at  change_instant_domain NOT NULL,
    new_value   varchar(20)           NOT NULL,
    PRIMARY KEY (person_id, changed_at)
);

INSERT INTO converter_id_change (person_id, changed_at, new_value) VALUES
    (1, '2007-08-22 00:00:00+00', 'midnight'),
    (1, '2007-08-22 02:24:00+00', 'small hours');

-- Converter-diverged foreign key fixture. The converter above is selected by type
-- (`includeTypes: org_code_domain`), so it lands on both ends of the converter_campus FK at once
-- and both sides generate as Field<String>. A consumer whose jOOQ codegen selects by column path
-- instead gets a converter on one end only, and the two ends of the foreign key then *diverge*:
-- the referencing column stays raw and the referenced column carries the converted user type.
--
-- The table below reproduces that divergence with no build-configuration change. Its org_code is
-- declared as plain `bigint` rather than as org_code_domain, so it escapes the type-selected
-- forcedType and generates as Field<Long>, while the converter_org.org_code it references stays
-- Field<String>. A generated `child.ORG_CODE.eq(parent.ORG_CODE)` therefore does not compile,
-- which is the whole fault: a Converter is a client-side type mapping only, so both columns are
-- the same SQL type and the emitted predicate was always valid SQL.
--
-- Kept as a second table rather than by re-pointing the forcedType at one column: narrowing the
-- existing rule by path would convert converter_campus.org_code back to Long and destroy the
-- both-ends-converted coverage that pins the split-query VALUES-cell bind. The two fixtures test
-- different things and both are wanted.
CREATE TABLE diverged_ref_child (
    child_id    serial      PRIMARY KEY,
    child_name  varchar(50) NOT NULL,
    org_code    bigint      NOT NULL REFERENCES converter_org(org_code)
);

INSERT INTO diverged_ref_child (child_id, child_name, org_code) VALUES
    (1, 'Diverged Tromsø',    186),
    (2, 'Diverged Trondheim', 1120),
    (3, 'Diverged Gjøvik',    1120);

-- Second participant for the single-cardinality multi-table polymorphic reference that reaches the
-- diverged key. That emitter arm compares the child column against a value read out of the parent
-- record rather than against another column or a VALUES cell, which is the one comparison shape
-- whose reconciliation rests on a bind, so it is the arm most worth proving against a real
-- database. It needs a sibling participant that auto-discovers its own foreign key, exactly as the
-- category_label fixture does for CategoryRef.
--
-- The sibling's primary key is a key of its own rather than the child_id it joins on, and its type
-- is load-bearing twice over. The emitter's stage-1 statement unions one branch per participant and
-- projects each branch's key as __pk0__, so the two keys must agree on the *Java* type or the
-- generated module does not compile, and on the *SQL* type or PostgreSQL rejects the union. A
-- converter makes those two demands pull apart: converter_org.org_code is a bigint that generates as
-- String, so a varchar key satisfies the compiler and then fails at runtime with "UNION types
-- character varying and bigint cannot be matched". Declaring the sibling's key on org_code_domain
-- settles both at once, and is what a real schema keyed on a shared code domain looks like anyway.
CREATE TABLE diverged_child_label (
    label_code  org_code_domain PRIMARY KEY,
    child_id    integer         NOT NULL UNIQUE REFERENCES diverged_ref_child(child_id),
    label       varchar(50)     NOT NULL
);

-- Deliberately left empty, the way no category_label row shares the CategoryRef fixture's isolating
-- category_id. The field it participates in is single-cardinality, so a populated sibling would make
-- which participant answers depend on how the two key values happen to sort, and the execution-tier
-- assertion would be reading a numeric accident rather than the correlation under test. The branch
-- is still emitted and still executed as part of the union, which is what proves the two keys agree
-- on their SQL type; a populated sibling beside a populated diverged branch is covered by the list
-- field instead, whose second participant is converter_campus.

-- A second referrer of converter_org that escapes the converter the way diverged_ref_child does:
-- its org_code is a plain bigint, so it generates as Field<Long> against the referenced
-- Field<String>. A union over the two is what lets a verdict be told apart per branch, since with
-- one such table the branch a per-participant route applies at and its sibling are the same table.
CREATE TABLE diverged_ref_sibling (
    sibling_id    serial      PRIMARY KEY,
    sibling_name  varchar(50) NOT NULL,
    org_code      bigint      NOT NULL REFERENCES converter_org(org_code)
);

-- A composite foreign key into converter_campus_term whose first column escapes the converter.
-- org_code is a plain bigint, Field<Long> against the referenced Field<String>, and term_no agrees
-- on integer. A landing that reaches every position of the key is then a tuple comparison in which
-- exactly one position diverges, which no single-column key can show.
CREATE TABLE diverged_term_ref (
    ref_id    serial   PRIMARY KEY,
    org_code  bigint   NOT NULL,
    term_no   integer  NOT NULL,
    FOREIGN KEY (org_code, term_no) REFERENCES converter_campus_term (org_code, term_no)
);

-- Two branch tables over which one written path is two walks. Each branch declares a foreign key
-- named link_fkey onto an intermediate table of its own, and each intermediate declares one named
-- rolle_fkey onto the one node table, so a @reference path of link_fkey then rolle_fkey resolves
-- against whichever branch it departs. The intermediates depart their second hop from columns of one
-- name, link_code, which makes the two second hops interchangeable to a walk that has lost track of
-- its branch; the branches depart their first hop from columns of different names, emne_code and
-- klasse_code, which makes that confusion show as a wrong column rather than as a doubled row.
-- Constraint names are per table in PostgreSQL, so both repeats are legal, as dup_gizmo_fk shows.
CREATE TABLE rolle (
    rollekode  varchar(20) PRIMARY KEY
);

CREATE TABLE emne_link (
    link_code  varchar(20) PRIMARY KEY,
    CONSTRAINT rolle_fkey FOREIGN KEY (link_code) REFERENCES rolle (rollekode)
);

CREATE TABLE klasse_link (
    link_code  varchar(20) PRIMARY KEY,
    CONSTRAINT rolle_fkey FOREIGN KEY (link_code) REFERENCES rolle (rollekode)
);

CREATE TABLE emnerolle (
    emne_code  varchar(20) PRIMARY KEY,
    CONSTRAINT link_fkey FOREIGN KEY (emne_code) REFERENCES emne_link (link_code)
);

CREATE TABLE klasserolle (
    klasse_code  varchar(20) PRIMARY KEY,
    CONSTRAINT link_fkey FOREIGN KEY (klasse_code) REFERENCES klasse_link (link_code)
);

-- R446 array-column fixture: a table carrying array-typed columns. jOOQ maps a PostgreSQL
-- `boolean[]` to `Field<Boolean[]>`, whose `getType().getName()` is the JVM binary descriptor
-- `[Ljava.lang.Boolean;` (not a source-form FQCN), which `ClassName.bestGuess` rejects. Before the
-- catalog-boundary type-lift, any code generation that enumerated this table's columns and emitted
-- a per-column `Class` literal crashed with
-- `IllegalArgumentException: couldn't make a guess for [Ljava.lang.Boolean;`.
-- `id` is the scalar PK a TableRecord-keyed @service child batches on; `flags` / `tags` are the
-- single-dimension array columns; `label` is a scalar control column.
CREATE TABLE array_holder (
    id     serial      PRIMARY KEY,
    flags  boolean[]   NOT NULL DEFAULT '{}',
    tags   text[],
    label  varchar(50)
);

-- ===========================
-- nodeidfixture schema
-- ===========================
--
-- Synthetic fixture tables used exclusively by NodeIdPipelineTest and the JooqCatalog
-- metadata probe tests. Generated by the NodeIdFixtureGenerator (see
-- graphitron-rewrite-fixtures-codegen) which appends __NODE_TYPE_ID / __NODE_KEY_COLUMNS
-- constants on `bar` and `baz` to model the shape Sikt's KjerneJooqGenerator emits in
-- production. `qux` is the negative-case table — no metadata.

CREATE SCHEMA nodeidfixture;

-- Composite-key NodeType, targeted by the generator's metadata hard-coding.
-- bar.id_1 references baz.id so NodeIdReferenceField tests have a reachable target.
CREATE TABLE nodeidfixture.baz (
    id   varchar(50) PRIMARY KEY
);

CREATE TABLE nodeidfixture.bar (
    id_1 varchar(50) NOT NULL REFERENCES nodeidfixture.baz(id),
    id_2 varchar(50) NOT NULL,
    name varchar(50),
    PRIMARY KEY (id_1, id_2)
);

-- Plain TableType — no metadata, and deliberately no `id` column so that any
-- `id: ID!` SDL field on this table lands on UnclassifiedField.
CREATE TABLE nodeidfixture.qux (
    name varchar(50) PRIMARY KEY
);

-- R377 fixture: single-key NodeType table whose __NODE_TYPE_ID ("10154") is a customized numeric
-- value distinct from any GraphQL type name. Used by NodeIdPipelineTest's R377 case to pin that the
-- decode helper for a @node + nesting-projection shape over one table resolves through the
-- @node-only NodeIndex (decode<TypeName>), not the typeId fallback (decode10154). The `label`
-- column gives a nesting-projection @table type a column to map so two object types can back the
-- same table.
CREATE TABLE nodeidfixture.shared_node (
    id    varchar(50) PRIMARY KEY,
    label varchar(50)
);

-- Shared-typeId pair. Both tables publish the same __NODE_TYPE_ID ("195"), modelling the
-- production shape where a family of tables share one platform type id. Before nodehood could be
-- inferred, a typeId collision could only be written with two explicit @node(typeId:)
-- declarations; these two make the *inferred* collision expressible, which is the shape the
-- uniqueness reduction has to catch on its own. Deliberately no column named `id`, so an
-- `id: ID!` SDL field resolves as the node's global id with no column shadowing in the way.
CREATE TABLE nodeidfixture.collide_a (
    key_a varchar(50) PRIMARY KEY,
    name  varchar(50)
);

CREATE TABLE nodeidfixture.collide_b (
    key_b varchar(50) PRIMARY KEY,
    name  varchar(50)
);

-- Shadowing shapes. A node's own `id` field publishes the encoded global id even when the backing
-- table has a column of that name; these two tables make both halves of that rule testable.
-- `plain_id` carries no metadata, so a node over it resolves its key columns from the primary key —
-- the shadowing branch that has nothing to do with the jOOQ generator.
CREATE TABLE nodeidfixture.plain_id (
    id   varchar(50) PRIMARY KEY,
    name varchar(50)
);

-- `keyed_elsewhere` publishes metadata keyed on `key_x` while also having an unrelated column
-- literally named `id`, so the shadowed column is not the key column. The encoded id is over
-- `key_x`; the `id` column is only exposable through @field.
CREATE TABLE nodeidfixture.keyed_elsewhere (
    key_x varchar(50) PRIMARY KEY,
    id    varchar(50),
    name  varchar(50)
);

-- R50 phase (g-B) rooted-at-parent fixture. Single-key NodeType `parent_node` whose
-- __NODE_KEY_COLUMNS pin the encode/decode key as `pk_id`, plus a child table whose FK
-- targets parent's *alternate* unique column `alt_key`. The FK column does not positionally
-- match the parent NodeType's keyColumn — encoding `child_ref.parent`'s NodeId from the
-- child row alone is impossible, so the rooted-at-parent JOIN-with-projection path must
-- read `parent_node.pk_id` through a join. See lift-nodeid-out-of-model.md "Fixture growth".
CREATE TABLE nodeidfixture.parent_node (
    pk_id   varchar(50) PRIMARY KEY,
    alt_key varchar(50) NOT NULL UNIQUE,
    name    varchar(50)
);

CREATE TABLE nodeidfixture.child_ref (
    child_id        varchar(50) PRIMARY KEY,
    parent_alt_key  varchar(50) NOT NULL REFERENCES nodeidfixture.parent_node(alt_key),
    note            varchar(50)
);

-- 23-column-PK NodeType for the R79 §6 arity > 22 rejection test. jOOQ's typed
-- Record/Row tops out at Row22, so a NodeType with > 22 key columns must be
-- rejected at classification time by NodeIdLeafResolver.resolve. This fixture is
-- deliberately the smallest > 22 case (23 keys); changing the column list requires
-- a matching update in NodeIdFixtureGenerator.METADATA so the synthetic
-- __NODE_TYPE_ID / __NODE_KEY_COLUMNS metadata stays consistent.
CREATE TABLE nodeidfixture.too_wide (
    k1  varchar(20) NOT NULL, k2  varchar(20) NOT NULL, k3  varchar(20) NOT NULL,
    k4  varchar(20) NOT NULL, k5  varchar(20) NOT NULL, k6  varchar(20) NOT NULL,
    k7  varchar(20) NOT NULL, k8  varchar(20) NOT NULL, k9  varchar(20) NOT NULL,
    k10 varchar(20) NOT NULL, k11 varchar(20) NOT NULL, k12 varchar(20) NOT NULL,
    k13 varchar(20) NOT NULL, k14 varchar(20) NOT NULL, k15 varchar(20) NOT NULL,
    k16 varchar(20) NOT NULL, k17 varchar(20) NOT NULL, k18 varchar(20) NOT NULL,
    k19 varchar(20) NOT NULL, k20 varchar(20) NOT NULL, k21 varchar(20) NOT NULL,
    k22 varchar(20) NOT NULL, k23 varchar(20) NOT NULL,
    PRIMARY KEY (k1, k2, k3, k4, k5, k6, k7, k8, k9, k10, k11, k12,
                 k13, k14, k15, k16, k17, k18, k19, k20, k21, k22, k23)
);

-- Rows of the 23-column-key table and a child table referencing it by its whole key, so a lookup keyed
-- by every column, a child lookup and a child load under a row of it, and a @service handing back its
-- records run end to end with a key wider than jOOQ's typed rows carry. Row b has no child.
INSERT INTO nodeidfixture.too_wide (k1, k2, k3, k4, k5, k6, k7, k8, k9, k10, k11, k12, k13, k14, k15, k16, k17, k18, k19, k20, k21, k22, k23) VALUES
    ('a1', 'a2', 'a3', 'a4', 'a5', 'a6', 'a7', 'a8', 'a9', 'a10', 'a11', 'a12', 'a13', 'a14', 'a15', 'a16', 'a17', 'a18', 'a19', 'a20', 'a21', 'a22', 'a23'),
    ('b1', 'b2', 'b3', 'b4', 'b5', 'b6', 'b7', 'b8', 'b9', 'b10', 'b11', 'b12', 'b13', 'b14', 'b15', 'b16', 'b17', 'b18', 'b19', 'b20', 'b21', 'b22', 'b23'),
    ('c1', 'c2', 'c3', 'c4', 'c5', 'c6', 'c7', 'c8', 'c9', 'c10', 'c11', 'c12', 'c13', 'c14', 'c15', 'c16', 'c17', 'c18', 'c19', 'c20', 'c21', 'c22', 'c23');

CREATE TABLE nodeidfixture.too_wide_child (
    child_id integer PRIMARY KEY,
    k1  varchar(20) NOT NULL, k2  varchar(20) NOT NULL, k3  varchar(20) NOT NULL,
    k4  varchar(20) NOT NULL, k5  varchar(20) NOT NULL, k6  varchar(20) NOT NULL,
    k7  varchar(20) NOT NULL, k8  varchar(20) NOT NULL, k9  varchar(20) NOT NULL,
    k10 varchar(20) NOT NULL, k11 varchar(20) NOT NULL, k12 varchar(20) NOT NULL,
    k13 varchar(20) NOT NULL, k14 varchar(20) NOT NULL, k15 varchar(20) NOT NULL,
    k16 varchar(20) NOT NULL, k17 varchar(20) NOT NULL, k18 varchar(20) NOT NULL,
    k19 varchar(20) NOT NULL, k20 varchar(20) NOT NULL, k21 varchar(20) NOT NULL,
    k22 varchar(20) NOT NULL, k23 varchar(20) NOT NULL,
    note varchar(50) NOT NULL,
    CONSTRAINT too_wide_child_parent_fkey FOREIGN KEY (k1, k2, k3, k4, k5, k6, k7, k8, k9, k10, k11, k12, k13, k14, k15, k16, k17, k18, k19, k20, k21, k22, k23)
        REFERENCES nodeidfixture.too_wide (k1, k2, k3, k4, k5, k6, k7, k8, k9, k10, k11, k12, k13, k14, k15, k16, k17, k18, k19, k20, k21, k22, k23)
);

INSERT INTO nodeidfixture.too_wide_child (child_id, k1, k2, k3, k4, k5, k6, k7, k8, k9, k10, k11, k12, k13, k14, k15, k16, k17, k18, k19, k20, k21, k22, k23, note) VALUES
    (1, 'a1', 'a2', 'a3', 'a4', 'a5', 'a6', 'a7', 'a8', 'a9', 'a10', 'a11', 'a12', 'a13', 'a14', 'a15', 'a16', 'a17', 'a18', 'a19', 'a20', 'a21', 'a22', 'a23', 'a-first'),
    (2, 'a1', 'a2', 'a3', 'a4', 'a5', 'a6', 'a7', 'a8', 'a9', 'a10', 'a11', 'a12', 'a13', 'a14', 'a15', 'a16', 'a17', 'a18', 'a19', 'a20', 'a21', 'a22', 'a23', 'a-second'),
    (3, 'c1', 'c2', 'c3', 'c4', 'c5', 'c6', 'c7', 'c8', 'c9', 'c10', 'c11', 'c12', 'c13', 'c14', 'c15', 'c16', 'c17', 'c18', 'c19', 'c20', 'c21', 'c22', 'c23', 'c-only');

-- Reordered-FK fixture: composite FK whose own ordered referenced-column list
-- (the third TableField[] arg jOOQ codegen passes to Internal.createForeignKey)
-- differs from the parent's PRIMARY KEY declaration order. jOOQ's
-- ForeignKey.getKeyFields() returns the FK's own list (parallel to getFields());
-- ForeignKey.getKey().getFields() returns the referenced UniqueKey's own list
-- (PK declaration order). The two CAN differ — and do here. Heterogeneous types
-- (bigint + two varchar) make any positional pairing of the two non-parallel
-- lists a Field<Long>↔Field<String> compile-time mismatch in emitted SQL.
--
-- Schema shape mirrors the failing downstream case (Kompetansekrav →
-- Kompetansekrav_grunnlag composite FK with reordered referenced columns):
--   reordered_pk_parent declares its PK in order (pk_a bigint, pk_b varchar,
--     pk_c varchar);
--   reordered_fk_child's FOREIGN KEY clause references the parent's PK columns
--     in REVERSED order (pk_b, pk_c, pk_a), so the FK's own referenced-column
--     list is (pk_b, pk_c, pk_a) while getKey().getFields() returns
--     (pk_a, pk_b, pk_c).
CREATE TABLE nodeidfixture.reordered_pk_parent (
    pk_a bigint      NOT NULL,
    pk_b varchar(50) NOT NULL,
    pk_c varchar(50) NOT NULL,
    PRIMARY KEY (pk_a, pk_b, pk_c)
);

CREATE TABLE nodeidfixture.reordered_fk_child (
    child_id varchar(50) PRIMARY KEY,
    fk_b     varchar(50) NOT NULL,
    fk_c     varchar(50) NOT NULL,
    fk_a     bigint      NOT NULL,
    CONSTRAINT reordered_fk_child_parent_fkey
        FOREIGN KEY (fk_b, fk_c, fk_a)
        REFERENCES nodeidfixture.reordered_pk_parent (pk_b, pk_c, pk_a)
);

-- R114 multi-hop @reference on @nodeId, identity-carrying lift fixture.
-- Three-table chain modeled on the user's sak / soknad / opptak example: each FK
-- preserves the next step's source-side columns positionally by SQL name, so the
-- terminal hop's source-side tuple lifts back through the chain to a sub-tuple of
-- the first hop's source-side columns on the parent table.
--
--   level_a  (PK (k1, k2))                        — the NodeType target.
--   level_b  (PK (s, k1, k2),  FK to level_a on (k1, k2))
--   level_c  (PK (c, s, k1, k2), FK to level_b on (s, k1, k2))
--
-- Filtering level_c by levelAId (a NodeId encoding (k1, k2)) traverses the chain
-- level_c -> level_b -> level_a and lifts back to level_c.(k1, k2). Both adjacent
-- pairs satisfy the lift predicate (hop[1].sourceSide ⊂ hop[0].targetSide by SQL
-- name), so the emitted SQL is a single-table predicate on level_c.(k1, k2) —
-- no JOIN, no subquery — identical to single-hop direct-FK shape.
CREATE TABLE nodeidfixture.level_a (
    k1   varchar(20) NOT NULL,
    k2   varchar(20) NOT NULL,
    name varchar(50),
    PRIMARY KEY (k1, k2)
);

CREATE TABLE nodeidfixture.level_b (
    s    varchar(20) NOT NULL,
    k1   varchar(20) NOT NULL,
    k2   varchar(20) NOT NULL,
    name varchar(50),
    PRIMARY KEY (s, k1, k2),
    CONSTRAINT level_b_level_a_fk
        FOREIGN KEY (k1, k2) REFERENCES nodeidfixture.level_a (k1, k2)
);

CREATE TABLE nodeidfixture.level_c (
    c    varchar(20) NOT NULL,
    s    varchar(20) NOT NULL,
    k1   varchar(20) NOT NULL,
    k2   varchar(20) NOT NULL,
    name varchar(50),
    PRIMARY KEY (c, s, k1, k2),
    CONSTRAINT level_c_level_b_fk
        FOREIGN KEY (s, k1, k2) REFERENCES nodeidfixture.level_b (s, k1, k2)
);

-- Seed data for the R114 execution test: one level_a row, one level_b under it,
-- two level_c rows under that level_b plus a sibling under a different level_b.
INSERT INTO nodeidfixture.level_a (k1, k2, name) VALUES
    ('A1', 'A2', 'levelA-target'),
    ('Z1', 'Z2', 'levelA-other');

INSERT INTO nodeidfixture.level_b (s, k1, k2, name) VALUES
    ('S1', 'A1', 'A2', 'levelB-under-target'),
    ('S2', 'A1', 'A2', 'levelB-under-target-2'),
    ('S3', 'Z1', 'Z2', 'levelB-under-other');

INSERT INTO nodeidfixture.level_c (c, s, k1, k2, name) VALUES
    ('C1', 'S1', 'A1', 'A2', 'levelC-1'),
    ('C2', 'S1', 'A1', 'A2', 'levelC-2'),
    ('C3', 'S2', 'A1', 'A2', 'levelC-3'),
    ('C4', 'S3', 'Z1', 'Z2', 'levelC-other');

-- R114 lift-failure (translation) fixture. Same structure as the level_a/b/c chain
-- but with intermediate hops that drop key columns the next hop needs, so the lift
-- predicate fails. Used by NodeIdLeafResolverTest.MULTI_HOP_LIFT_TRANSLATION_REJECTED
-- and the parallel pipeline-tier case.
--
--   trans_a  (PK (a))                       — NodeType target with single key 'a'.
--   trans_b  (PK b, alt_a; FK to trans_a on alt_a -> a)        — hop1 target list = (b, alt_a).
--   trans_c  (PK c; FK to trans_b on b)     — hop2.sourceSide = (b); hop1.target = (b, alt_a)
--                                              by SQL name: 'b' is in hop1.target ✓ — but
--                                              the terminal hop's targetSide is (b), which
--                                              does NOT positionally match trans_a's keys (a),
--                                              so this routes to TranslatedFk, NOT a lift
--                                              failure. To force lift failure we use a
--                                              different shape: see lift_fail_a/b/c below.
--
-- For genuine lift failure: hop1.target list does NOT contain hop2.source by name.
CREATE TABLE nodeidfixture.lift_fail_a (
    k1   varchar(20) NOT NULL,
    k2   varchar(20) NOT NULL,
    PRIMARY KEY (k1, k2)
);

CREATE TABLE nodeidfixture.lift_fail_b (
    b_id varchar(20) PRIMARY KEY,
    a_k1 varchar(20) NOT NULL,
    a_k2 varchar(20) NOT NULL,
    CONSTRAINT lift_fail_b_a_fk
        FOREIGN KEY (a_k1, a_k2) REFERENCES nodeidfixture.lift_fail_a (k1, k2)
);

-- lift_fail_c FKs to lift_fail_b on (b_id), but lift_fail_b -> lift_fail_a uses
-- (a_k1, a_k2) as the FK source — neither 'a_k1' nor 'a_k2' appears in lift_fail_b's
-- targetSide list when reached from c (which is just 'b_id'). The lift predicate at
-- hop[1] requires hop[1].sourceSide ('a_k1', 'a_k2') ⊂ hop[0].targetSide ('b_id') by
-- SQL name — fails on both columns. Test asserts the rejection.
CREATE TABLE nodeidfixture.lift_fail_c (
    c_id   varchar(20) PRIMARY KEY,
    fk_b   varchar(20) NOT NULL,
    CONSTRAINT lift_fail_c_b_fk
        FOREIGN KEY (fk_b) REFERENCES nodeidfixture.lift_fail_b (b_id)
);

-- Two columns whose quoted names differ only in case, which Postgres keeps apart and a
-- case-insensitive match does not: an authored spelling that folds onto both answers to two
-- columns, and resolving it to either would be a silent pick.
CREATE TABLE nodeidfixture.case_twins (
    id     varchar(20) PRIMARY KEY,
    "Code" varchar(20) NOT NULL,
    "code" varchar(20) NOT NULL UNIQUE,
    -- Named, because Postgres would name it case_twins_Code_key beside case_twins_code_key, which
    -- the default naming spells alike too.
    CONSTRAINT case_twins_capital_code_key UNIQUE ("Code")
);

-- Node metadata keyed off a column that is not the primary key, with a third unique column an
-- author can pin, so the three key-column tiers each name a different column and a precedence
-- between them is visible rather than coincident.
CREATE TABLE nodeidfixture.published_elsewhere (
    id   varchar(20) PRIMARY KEY,
    code varchar(20) NOT NULL UNIQUE,
    alt  varchar(20) NOT NULL UNIQUE
);

-- ===========================
-- idreffixture schema
-- ===========================
--
-- Synthetic fixture for IdReferenceField synthesis shim tests. `studieprogram` is the
-- target table; it receives __NODE_TYPE_ID / __NODE_KEY_COLUMNS via NodeIdFixtureGenerator
-- so that catalog.nodeIdMetadata("studieprogram") returns present, satisfying the shim
-- gate.  Two FKs from `studierett` to `studieprogram` exercise two qualifier shapes:
--
--   FK1 studierett.studieprogram_id -> studieprogram.studieprogram_id
--       HAR role (src col = tgt col) -> qualifier "StudieprogramId"
--       raw map key "studieprogram_id" coincides with the source column name, so the
--       shim-before-column-lookup ordering determines whether the field becomes
--       IdReferenceField (shim wins) or ColumnField (column lookup wins).
--
--   FK2 studierett.registrar_studieprogram -> studieprogram.studieprogram_id
--       Role prefix "registrar_studieprogram_" -> qualifier "RegistrarStudieprogramStudieprogramId"
--       raw map key "registrar_studieprogram_studieprogram_id" does NOT match any column
--       on studierett, so without the shim the field is Unresolved.

CREATE SCHEMA idreffixture;

CREATE TABLE idreffixture.studieprogram (
    studieprogram_id varchar(50) PRIMARY KEY
);

CREATE TABLE idreffixture.studierett (
    studierett_id        serial      PRIMARY KEY,
    studieprogram_id     varchar(50) REFERENCES idreffixture.studieprogram(studieprogram_id),
    registrar_studieprogram varchar(50) REFERENCES idreffixture.studieprogram(studieprogram_id)
);

-- ===========================
-- multischema fixture: two schemas exercising R78 multi-schema correctness.
-- ===========================
--
-- Two schemas with overlapping table names ('event' in both) and a cross-
-- schema FK (multischema_b.gadget -> multischema_a.widget). Used by R78
-- pipeline + compilation tests for FQN emission and resolution-time
-- disambiguation. Part of the fixture catalog, whose codegen writes each
-- schema into a sub-package (<root>.multischema_a.tables.X,
-- <root>.multischema_b.tables.X).

CREATE SCHEMA multischema_a;
CREATE SCHEMA multischema_b;

-- Schema A: 'widget' is unique to A (exercises unqualified-and-unique
-- @table resolution); 'event' collides with B (exercises qualified-only
-- resolution and the structured ambiguity rejection on unqualified usage).

CREATE TABLE multischema_a.widget (
    widget_id  serial      PRIMARY KEY,
    name       varchar(50) NOT NULL
);

CREATE TABLE multischema_a.event (
    event_id   serial      PRIMARY KEY,
    name       varchar(50) NOT NULL
);

-- R442 pipeline fixture: an additive, uniquely-named table holding an in-schema FK into
-- multischema_a.event. The 'event' bare name collides across multischema_a / multischema_b, so a
-- concrete condition-method table parameter typed multischema_a.tables.Event vs
-- multischema_b.tables.Event can only be told apart by jOOQ class identity, not the bare-vs-qualified
-- name string that checkConcreteParamTable used before R442. This backs where-filter *source*-operand
-- coverage: a {table: "event_log", condition:} hop off a parent @table(name: "multischema_a.event")
-- carries the qualified parent echo on the source operand. (Target-position coverage rides a terminal
-- condition hop instead; the where-filter FK-endpoint path resolves 'event' by bare name and is
-- ambiguous, which is R440's scope, not R442's.)
CREATE TABLE multischema_a.event_log (
    event_log_id  serial      PRIMARY KEY,
    event_id      int         NOT NULL REFERENCES multischema_a.event(event_id),
    note          varchar(50)
);

-- R395 execution-tier fixture: a single-table discriminated interface living in a NAMED schema
-- (multischema_a) with a lowercase real name. The discriminator column signal_kind routes rows to
-- two concrete types; widget_id is an in-schema FK into multischema_a.widget so one participant can
-- carry a cross-table @reference, exercising the cross-table subselect's discriminator gate under a
-- non-default schema. The SDL spells @table(name: "signal") (unqualified, lowercase); 'signal' is
-- unique to multischema_a, so it resolves there, yet jOOQ renders the FROM token schema-qualified as
-- "multischema_a"."signal". A discriminator qualifier built from the bare directive string emits
-- "signal"."signal_kind" and omits the schema, so it never matches FROM; before R395 Postgres
-- rejected the query with "missing FROM-clause entry". This pins the schema-qualification dimension;
-- the uppercase/case-mismatch dimension is pinned at the unit tier (TypeFetcherGeneratorTest's
-- INTERFACE_BASE fixture), not here.
CREATE TABLE multischema_a.signal (
    signal_id    serial      PRIMARY KEY,
    signal_kind  varchar(20) NOT NULL,
    label        varchar(50) NOT NULL,
    widget_id    int         REFERENCES multischema_a.widget(widget_id)
);

-- Schema B: 'gadget' is unique to B; its widget_id is a cross-schema FK
-- into multischema_a.widget. The FK constraint is held on multischema_b
-- (jOOQ exposes this as ForeignKey.getTable().getSchema() == multischema_b),
-- so the @reference Keys-class lookup must route to multischema_b.Keys —
-- not the FK target's schema. 'event' here collides with multischema_a.event.

CREATE TABLE multischema_b.gadget (
    gadget_id  serial      PRIMARY KEY,
    widget_id  int         NOT NULL REFERENCES multischema_a.widget(widget_id),
    note       varchar(50)
);

CREATE TABLE multischema_b.event (
    event_id   serial      PRIMARY KEY,
    code       varchar(50) NOT NULL
);

-- One index name in both schemas (index names are schema-scoped), over one column in A and two
-- in B: a union over the two event tables ordered by that index resolves unequal arity per
-- participant, which the union-ordering agreement rule rejects.

-- R440: a 'note' table in BOTH schemas, each with an FK explicitly named 'note_event_fk' into its
-- OWN schema's 'event'. This yields the two collisions the earlier fixture lacked: (1) the FK
-- target is 'event', a bare table name that collides across schemas and is reached via FK
-- synthesis, and (2) the FK CONSTRAINT name 'note_event_fk' is identical in both schemas. Postgres
-- scopes constraint names per TABLE (not per schema), so a name shared by one table in each schema
-- is trivially legal, and even two tables in the SAME schema may reuse a name (see the dup_gizmo_fk
-- pair below). Before R440 the bare-name
-- endpoint lookup returned Ambiguous (join fails) and the bare-name FK lookup silently returned the
-- first schema's FK (wrong-join hazard). Class-identity / reference-identity resolution fixes both.
CREATE TABLE multischema_a.note (
    note_id    serial      PRIMARY KEY,
    event_id   int,
    body       varchar(50) NOT NULL,
    CONSTRAINT note_event_fk FOREIGN KEY (event_id) REFERENCES multischema_a.event(event_id)
);

CREATE TABLE multischema_b.note (
    note_id    serial      PRIMARY KEY,
    event_id   int,
    body       varchar(50) NOT NULL,
    CONSTRAINT note_event_fk FOREIGN KEY (event_id) REFERENCES multischema_b.event(event_id)
);

-- One table name three schemas declare, public among them, so an unqualified @table(name: "ledger")
-- has three candidate tables and is ambiguous, where a qualified one names one.
CREATE TABLE ledger (
    ledger_id serial      PRIMARY KEY,
    entry     varchar(50) NOT NULL
);

CREATE TABLE multischema_a.ledger (
    ledger_id serial      PRIMARY KEY,
    entry     varchar(50) NOT NULL
);

CREATE TABLE multischema_b.ledger (
    ledger_id serial      PRIMARY KEY,
    entry     varchar(50) NOT NULL
);

-- Same-named indexes across the two schemas (index names are schema-scoped), for the union-ordering
-- agreement rule. event_order_idx covers one column in A and two in B, an unequal arity the rule
-- rejects. note_order_idx covers event_id in A and note_id in B, so an order over it agrees with a
-- fields: order over event_id on one participant only, which makes the two distinct order slots.
CREATE INDEX event_order_idx ON multischema_a.event (name);
CREATE INDEX event_order_idx ON multischema_b.event (code, event_id);
CREATE INDEX note_order_idx ON multischema_a.note (event_id);
CREATE INDEX note_order_idx ON multischema_b.note (note_id);

-- One table-valued function name in both schemas, taking no parameters: a routine spelled bare is
-- ambiguous between them, a qualified spelling picks one, and the call surface has arity zero.
CREATE FUNCTION multischema_a.ms_ping() RETURNS TABLE(n integer) LANGUAGE sql STABLE AS $$ SELECT 1 $$;
CREATE FUNCTION multischema_b.ms_ping() RETURNS TABLE(n integer) LANGUAGE sql STABLE AS $$ SELECT 2 $$;

-- A function in one schema whose result names another schema's key: widget_id is multischema_a.widget's
-- primary key, so the result is keyed by name to a table of the sibling schema in the same catalog, the
-- shape a catalog of several schemas carries wherever one schema's functions read another's tables.
CREATE FUNCTION multischema_b.widgets_named(prefix text) RETURNS TABLE(widget_id integer, name varchar)
    LANGUAGE sql STABLE AS $$ SELECT w.widget_id, w.name FROM multischema_a.widget w WHERE w.name LIKE prefix || '%' $$;

-- R512: within-schema duplicate constraint name. 'gizmo' plus two holder tables (dup_one, dup_two)
-- in the SAME schema (multischema_a), each carrying an FK named 'dup_gizmo_fk' into 'gizmo'. Postgres
-- scopes constraint names per table, so two tables in one schema reusing a name is legal. This is the
-- topology a (schema, constraint-name) pair does NOT uniquely identify: a schema-qualified key:
-- 'multischema_a.dup_gizmo_fk' narrows to multischema_a but still matches two FKs, so it flows into
-- findForeignKey's existing distinct-then-Ambiguous ending (with the source table breaking the tie
-- through the soft source-scope). Isolated from the note_event_fk collision so those assertions stay
-- untouched; gizmo/dup_one/dup_two are referenced by nothing else in the fixture.
CREATE TABLE multischema_a.gizmo (
    gizmo_id   serial      PRIMARY KEY,
    label      varchar(50) NOT NULL
);

CREATE TABLE multischema_a.dup_one (
    dup_one_id serial      PRIMARY KEY,
    gizmo_id   int,
    CONSTRAINT dup_gizmo_fk FOREIGN KEY (gizmo_id) REFERENCES multischema_a.gizmo(gizmo_id)
);

CREATE TABLE multischema_a.dup_two (
    dup_two_id serial      PRIMARY KEY,
    gizmo_id   int,
    CONSTRAINT dup_gizmo_fk FOREIGN KEY (gizmo_id) REFERENCES multischema_a.gizmo(gizmo_id)
);

-- R83 execution-tier seed: minimal rows so a query that traverses the cross-schema
-- FK (gadget -> widget) round-trips end-to-end. Keeps the dataset small enough
-- that pagination / ordering concerns stay out of scope: one widget, two gadgets
-- pointing at it, plus one row in each event collision table to prove qualified
-- @table resolution serves real data.
INSERT INTO multischema_a.widget (widget_id, name) VALUES (1, 'alpha-widget');
INSERT INTO multischema_a.event  (event_id,  name) VALUES (10, 'launch-a');
INSERT INTO multischema_b.event  (event_id,  code) VALUES (20, 'B-001');
INSERT INTO multischema_b.gadget (gadget_id, widget_id, note) VALUES (100, 1, 'first-gadget');
INSERT INTO multischema_b.gadget (gadget_id, widget_id, note) VALUES (101, 1, 'second-gadget');

-- R440: one note row per schema so the colliding-FK fixture can round-trip at the execution tier.
INSERT INTO multischema_a.note (note_id, event_id, body) VALUES (200, 10, 'note-a');
INSERT INTO multischema_b.note (note_id, event_id, body) VALUES (300, 20, 'note-b');

-- A second schema-A event and note, the event's name sorting before 'launch-a' while its note's id
-- sorts after 'note-a': a list of notes ordered by their event's name (a sort key path: over
-- note_event_fk into 'event', a table name both schemas declare) comes back in a different order
-- from its ids.
INSERT INTO multischema_a.event  (event_id,  name) VALUES (11, 'kickoff-a');
INSERT INTO multischema_a.note (note_id, event_id, body) VALUES (201, 11, 'note-kickoff');

-- R395 seed: two ALERT rows (one of which a NoticeSignal does not match) and one NOTICE row, with
-- the ALERT rows carrying an FK to the seeded widget so the cross-table @reference resolves.
INSERT INTO multischema_a.signal (signal_id, signal_kind, label, widget_id) VALUES (1, 'ALERT',  'disk-full', 1);
INSERT INTO multischema_a.signal (signal_id, signal_kind, label, widget_id) VALUES (2, 'NOTICE', 'login',     NULL);
INSERT INTO multischema_a.signal (signal_id, signal_kind, label, widget_id) VALUES (3, 'ALERT',  'cpu-high',  1);

-- @pivot execution fixtures: narrow (owner-key..., discriminator, value) attribute tables pivoted
-- into wide records by the generator. Three shapes: a single-key translation table over film
-- (two value columns, so one projection type serves two @pivot usages), a composite-key
-- translation table over film_actor (the pivot correlation is arity-generic), and a numeric
-- price-by-currency table (the value type is arbitrary, not just text; slot names equal the
-- tokens so the identity mapping applies). Seeds deliberately leave discriminator values
-- unpopulated (null-slot assertions) and leave film 2 with no attribute rows at all (a row-less
-- parent must yield a projection record of null slots, never a null record, on both deliveries).
CREATE TABLE film_translation (
    film_id     int         NOT NULL REFERENCES film(film_id),
    lang_code   varchar(3)  NOT NULL,
    title_txt   varchar(255),
    tagline_txt varchar(255),
    PRIMARY KEY (film_id, lang_code)
);

CREATE TABLE film_actor_note (
    actor_id   int         NOT NULL,
    film_id    int         NOT NULL,
    lang_code  varchar(3)  NOT NULL,
    note_txt   varchar(255),
    PRIMARY KEY (actor_id, film_id, lang_code),
    FOREIGN KEY (actor_id, film_id) REFERENCES film_actor(actor_id, film_id)
);

-- Shapes a @reference path passes through, for the fan-out advisory. film_actor_credit is a junction
-- carrying its own key column, lang_code, which neither the step arriving from film_actor nor the
-- step leaving for actor binds, so it may hold several rows per pair. stint and stint_single carry
-- one person per crew member and differ in their uniqueness: stint's is over the person and the
-- date, which a path binding the person alone does not pin; stint_single's is over the person.
CREATE TABLE film_actor_credit (
    actor_id   int         NOT NULL,
    film_id    int         NOT NULL,
    lang_code  varchar(3)  NOT NULL,
    PRIMARY KEY (actor_id, film_id, lang_code),
    CONSTRAINT film_actor_credit_pair_fkey FOREIGN KEY (actor_id, film_id)
        REFERENCES film_actor(actor_id, film_id),
    CONSTRAINT film_actor_credit_actor_id_fkey FOREIGN KEY (actor_id) REFERENCES actor(actor_id)
);

CREATE TABLE stint_person (
    person_id  int  PRIMARY KEY
);

CREATE TABLE stint_crew (
    person_id  int  PRIMARY KEY
);

CREATE TABLE stint (
    person_id   int   NOT NULL,
    valid_from  date  NOT NULL,
    CONSTRAINT stint_person_from_key UNIQUE (person_id, valid_from),
    CONSTRAINT stint_person_fkey FOREIGN KEY (person_id) REFERENCES stint_person(person_id),
    CONSTRAINT stint_crew_fkey FOREIGN KEY (person_id) REFERENCES stint_crew(person_id)
);

CREATE TABLE stint_single (
    person_id   int   NOT NULL,
    valid_from  date  NOT NULL,
    CONSTRAINT stint_single_person_key UNIQUE (person_id),
    CONSTRAINT stint_single_person_fkey FOREIGN KEY (person_id) REFERENCES stint_person(person_id),
    CONSTRAINT stint_single_crew_fkey FOREIGN KEY (person_id) REFERENCES stint_crew(person_id)
);

-- How a list with no order written is keyed when its table offers more than one way to identify a
-- row, one table per step of the ranking. stint_loose has no primary key and a unique key over a
-- column that admits NULL, which lets its NULL rows tie and so identifies nothing: the list falls
-- through to every column. stint_ranked has no primary key and three unique keys over NOT NULL
-- columns: the widest is named first, so fewer columns wins over the name, and the two narrow ones
-- are declared in the opposite order to their names, so the name decides between them.
-- stint_pk_ranked has a two-column primary key and a narrower NOT NULL unique key: the primary key
-- wins. No seed rows; the ordering stage is what reads them.
CREATE TABLE stint_loose (
    person_id   int          NOT NULL,
    badge_code  varchar(16)  UNIQUE,
    valid_from  date         NOT NULL
);

CREATE TABLE stint_ranked (
    person_id   int          NOT NULL,
    valid_from  date         NOT NULL,
    seat_code   varchar(16)  NOT NULL,
    badge_code  varchar(16)  NOT NULL,
    CONSTRAINT stint_ranked_a_wide_key UNIQUE (person_id, valid_from),
    CONSTRAINT stint_ranked_c_seat_key UNIQUE (seat_code),
    CONSTRAINT stint_ranked_b_badge_key UNIQUE (badge_code)
);

CREATE TABLE stint_pk_ranked (
    person_id   int          NOT NULL,
    valid_from  date         NOT NULL,
    seat_code   varchar(16)  NOT NULL,
    CONSTRAINT stint_pk_ranked_pkey PRIMARY KEY (person_id, valid_from),
    CONSTRAINT stint_pk_ranked_seat_key UNIQUE (seat_code)
);

-- A one-to-one extension whose unique foreign key admits NULL: an equality join never matches a
-- NULL, so the unique key still lets each stint_person reach at most one badge, which is what an
-- ordering path from stint_person may follow. No seed rows; the classification is what reads it.
CREATE TABLE stint_badge (
    badge_id   serial       PRIMARY KEY,
    person_id  int          UNIQUE,
    label      varchar(50)  NOT NULL,
    CONSTRAINT stint_badge_person_fkey FOREIGN KEY (person_id) REFERENCES stint_person(person_id)
);

-- Ordering by a related column named like the parent's own key: squad.member_id (the squad's
-- founding member) shares its name with squad_member's primary key, and every member of a squad
-- reads the same value through the to-one squad_member -> squad hop. Members 1 and 2 tie on 1,
-- members 3 to 5 on 3, so a connection ordered by that key alone pages correctly only when the
-- member's own key is appended to break the ties.
CREATE TABLE squad (
    squad_id   int  PRIMARY KEY,
    member_id  int  NOT NULL
);

CREATE TABLE squad_member (
    member_id  int  PRIMARY KEY,
    squad_id   int  NOT NULL,
    CONSTRAINT squad_member_squad_id_fkey FOREIGN KEY (squad_id) REFERENCES squad(squad_id)
);

INSERT INTO squad (squad_id, member_id) VALUES (1, 1), (2, 3);
INSERT INTO squad_member (member_id, squad_id) VALUES (1, 1), (2, 1), (3, 2), (4, 2), (5, 2);

CREATE TABLE film_price (
    film_id       int          NOT NULL REFERENCES film(film_id),
    currency_code varchar(3)   NOT NULL,
    amount        numeric(8,2),
    PRIMARY KEY (film_id, currency_code)
);

-- A film_id-keyed table whose composite self-FK repeats the tenant column: under the multi-tenant
-- build's <tenantColumn>film_id</tenantColumn>, an UPDATE repointing parent_scene_no writes
-- film_id in SET through the reference, a value the walker already checks equal to the row's own
-- id. No seed rows; the tenant-routing execution test seeds the tenant databases itself.
CREATE TABLE film_scene (
    film_id         int NOT NULL REFERENCES film(film_id),
    scene_no        int NOT NULL,
    parent_scene_no int,
    label           varchar(100),
    PRIMARY KEY (film_id, scene_no),
    CONSTRAINT film_scene_parent_fk
        FOREIGN KEY (film_id, parent_scene_no)
        REFERENCES film_scene (film_id, scene_no)
);

-- A @table host whose columns are named like the projection type's slots, so the same plain
-- projection type is also reachable as an ordinary nested object (the dual-use coexistence case).
-- language_id is a nullable reference, so a nesting type holding a reference joined from it has
-- a presence column that is null exactly when the reference is.
CREATE TABLE pivot_nesting_host (
    host_id      serial      PRIMARY KEY,
    nn           varchar(50),
    nb           varchar(50),
    se           varchar(50),
    en           varchar(50),
    language_id  int         REFERENCES language(language_id)
);

-- Film 1: nob + nno populated, sme + eng absent (null slots). Film 3: only nob, and only the
-- tagline column carries a value for nno (per-value-column independence). Film 2: no rows at all.
INSERT INTO film_translation (film_id, lang_code, title_txt, tagline_txt) VALUES
    (1, 'nob', 'AKADEMIET DINOSAUR', 'Et episk drama'),
    (1, 'nno', 'AKADEMIET DINOSAUR (nynorsk)', NULL),
    (3, 'nob', 'TILPASNINGSHOL', NULL),
    (3, 'nno', NULL, 'Ein sær komedie');

-- Composite-key notes: (actor 1, film 1) carries two languages; (actor 2, film 1) none.
INSERT INTO film_actor_note (actor_id, film_id, lang_code, note_txt) VALUES
    (1, 1, 'nob', 'hovedrolle'),
    (1, 1, 'eng', 'lead role');

-- Prices: film 1 has NOK and EUR (USD stays null); film 2 none.
INSERT INTO film_price (film_id, currency_code, amount) VALUES
    (1, 'NOK', 49.90),
    (1, 'EUR', 4.20);

-- Host 1 stays first: PivotExecutionTest reads it by position. Hosts 2 and 3 serve the nesting
-- null contract: every column null (a nullable wrapper resolves to null), and nb alone set (the
-- wrapper's presence does not depend on which of its fields the query selects).
INSERT INTO pivot_nesting_host (host_id, nn, nb, se, en, language_id) VALUES
    (1, 'nn-vert', 'nb-vert', NULL, 'en-host', 2),
    (2, NULL, NULL, NULL, NULL, NULL),
    (3, NULL, 'nb-only', NULL, NULL, NULL);

-- Execution-tier fixture for the ordering contract on a @splitQuery child list whose target has
-- NO PRIMARY KEY. A consumer reported this shape: a batched child list over a keyless relation,
-- ordered by @defaultOrder(fields:), whose rows came back in raw storage order. The reported
-- target was a database view; what actually drives the case is the missing primary key, not the
-- view, so a keyless table reproduces it exactly and costs no synthetic-key codegen config.
--
-- Why this population cannot opt out: with no primary key on the target, the deterministic-order
-- validator has no key to fall back on, so it *compels* an explicit @defaultOrder on any list
-- field returning this table ("add a primary key to the target table, or use @defaultOrder or
-- @orderBy"), and a keyless relation has no primary key to add. The author is therefore required
-- to declare exactly the ordering contract the batched emission used to discard.
CREATE TABLE role_holder (
    holder_id   integer     PRIMARY KEY,
    holder_name varchar(64) NOT NULL
);

CREATE TABLE role_assignment (
    holder_id integer     NOT NULL REFERENCES role_holder(holder_id),
    role_code varchar(16) NOT NULL,
    role_name varchar(64) NOT NULL
);

INSERT INTO role_holder (holder_id, holder_name) VALUES
    (1, 'Holder One'),
    (2, 'Holder Two');

-- Insertion order contradicts role_code order for BOTH holders, deliberately: an unordered fetch
-- returns each holder's rows in storage order (ZETA, ALFA, MIKE), so an assertion on the declared
-- sort fails against an emission that drops it. A fixture seeded in sort order would pass
-- vacuously and pin nothing.
INSERT INTO role_assignment (holder_id, role_code, role_name) VALUES
    (1, 'ZETA',  'Zeta role'),
    (1, 'ALFA',  'Alfa role'),
    (1, 'MIKE',  'Mike role'),
    (2, 'YOTA',  'Yota role'),
    (2, 'BRAVO', 'Bravo role');

-- The roles a holder holds, each once: role_assignment's rows under a unique key over
-- (holder_id, role_code). A lookup by role_code under a holder answers one slot per key, so its key
-- with the column the path from the holder binds, holder_id, has to identify a row; role_assignment
-- stays keyless, the fixture of a table with no key at all, and this table is the one keyed so.
CREATE TABLE role_holding (
    holder_id integer     NOT NULL REFERENCES role_holder(holder_id),
    role_code varchar(16) NOT NULL,
    role_name varchar(64) NOT NULL,
    UNIQUE (holder_id, role_code)
);

INSERT INTO role_holding (holder_id, role_code, role_name)
    SELECT holder_id, role_code, role_name FROM role_assignment;

-- A table jOOQ generates no record class for: this module's codegen names it in recordsExcludes,
-- which is a configuration a consumer's codegen can have. Its rows then bind to org.jooq.Record,
-- which names no class, so a type bound to it stands on a table and is backed by no class. Here so
-- a capture meets that case the way it meets every other, rather than a test stating it.
CREATE TABLE recordless_note (
    note_id integer      PRIMARY KEY,
    body    varchar(100) NOT NULL
);

-- A table with a jOOQ embeddable: this module's codegen groups starts_on and ends_on into period,
-- generated as a field of the table class beside the columns it covers, which is a configuration a
-- consumer's codegen can have. Here so a capture meets an embeddable the way it meets every other
-- table, and the catalog's column readers can be seen to leave it out. Named for that; no other
-- example reads it.
CREATE TABLE embedded_period (
    period_id integer PRIMARY KEY,
    label     varchar(100) NOT NULL,
    starts_on date NOT NULL,
    ends_on   date
);

-- A table whose record reads one column through a renamed getter: this module's codegen names
-- description's getter readDescription, which is a configuration a consumer's generator strategy
-- can have. The record then declares no getDescription, so a capture finds no getter for that
-- column the way it would at such a consumer, and title keeps its default one beside it. Named for
-- that; no other example reads it.
CREATE TABLE renamed_getter_draft (
    draft_id    integer      PRIMARY KEY,
    title       varchar(100) NOT NULL,
    description text
);

-- Execution-tier fixture for the null contract of a single-object child with its own table, and
-- of nested objects holding references and lists. presence_detail holds at most one row per host
-- (the UNIQUE host_id), every mapped column nullable, so a row can exist with nothing in it. The
-- foreign keys run from the child to the host, so a reference from the host joins on the host's
-- own primary key, which is always set: whether the referenced row exists is the only question.
--   host 1: a detail row with both columns set, and one item
--   host 2: a detail row whose columns are all null, and no items
--   host 3: no detail row, and no items
--   host 4: a detail row with city alone set, and no items
--   host 5: a detail row whose columns are all null, and one item
CREATE TABLE presence_host (
    host_id integer     PRIMARY KEY,
    label   varchar(50)
);

CREATE TABLE presence_detail (
    detail_id integer     PRIMARY KEY,
    host_id   integer     NOT NULL UNIQUE REFERENCES presence_host(host_id),
    street    varchar(50),
    city      varchar(50)
);

CREATE TABLE presence_item (
    item_id integer     PRIMARY KEY,
    host_id integer     NOT NULL REFERENCES presence_host(host_id),
    name    varchar(50)
);

INSERT INTO presence_host (host_id, label) VALUES
    (1, 'full'),
    (2, NULL),
    (3, NULL),
    (4, NULL),
    (5, NULL);

INSERT INTO presence_detail (detail_id, host_id, street, city) VALUES
    (11, 1, 'Main Street 1', 'Oslo'),
    (12, 2, NULL, NULL),
    (14, 4, NULL, 'Bergen'),
    (15, 5, NULL, NULL);

INSERT INTO presence_item (item_id, host_id, name) VALUES
    (21, 1, 'first'),
    (25, 5, 'fifth');

-- ===========================
-- mutation field transaction scope fixtures
-- ===========================
--
-- MutationScopeExecutionTest reads back which writes of an owned-path mutation field survived.
-- MutationScopeService's @service mutations write marker rows here and then end the ways a field
-- can end. The deferred child's foreign key is checked only at commit, so an orphan insert passes
-- its statement and fails the field's commit.

CREATE TABLE public.mutation_scope_marker (
    id     serial PRIMARY KEY,
    marker text   NOT NULL,
    lsn    pg_lsn NOT NULL DEFAULT pg_current_wal_insert_lsn()
);

CREATE TABLE public.mutation_scope_deferred_parent (
    id integer PRIMARY KEY
);

CREATE TABLE public.mutation_scope_deferred_child (
    id        serial  PRIMARY KEY,
    parent_id integer NOT NULL REFERENCES public.mutation_scope_deferred_parent(id)
        DEFERRABLE INITIALLY DEFERRED,
    marker    text    NOT NULL
);

-- A marker row written by a routine, for the @routine write of the outbox begin-message fixture:
-- with every mutation field writing a begin message, the routine's row comes after it.
CREATE OR REPLACE FUNCTION public.mutation_scope_mark(
    p_marker TEXT
) RETURNS TABLE(id INTEGER)
LANGUAGE sql VOLATILE
AS $$
    INSERT INTO mutation_scope_marker (marker) VALUES (p_marker)
    RETURNING mutation_scope_marker.id
$$;

-- ===========================
-- single-schema fixture: one schema generated on its own, into the root package.
-- ===========================
--
-- The fixture catalog reads every other schema here and writes each into a sub-package, the
-- layout a consumer with several schemas has. This schema is generated by a codegen of its own,
-- pinned to it with <inputSchema>, so its classes sit in the root package, the layout a consumer
-- with one schema has. JooqCatalog's layout tests ask it and the fixture catalog the same
-- questions; a test whose subject is a different catalog reaches for it as the generated model
-- the fixture catalog shares nothing with. It mirrors what those questions need: a node table,
-- a child with a composite key and a foreign key to it, an index, and a table-valued function.

CREATE SCHEMA singleschema;

CREATE TABLE singleschema.solo_parent (
    parent_id integer     PRIMARY KEY,
    name      varchar(50) NOT NULL
);

CREATE TABLE singleschema.solo_child (
    parent_id integer     NOT NULL REFERENCES singleschema.solo_parent(parent_id),
    seq       integer     NOT NULL,
    label     varchar(50),
    PRIMARY KEY (parent_id, seq)
);

CREATE INDEX solo_child_label_idx ON singleschema.solo_child (label);

CREATE FUNCTION singleschema.solo_children(p_parent_id integer)
RETURNS TABLE(seq integer, label text)
LANGUAGE sql STABLE
AS $$
    SELECT c.seq, c.label FROM singleschema.solo_child c WHERE c.parent_id = p_parent_id
$$;

-- The outbox table @outbox messages are written to, one business event per row: graphitron fills
-- type, the event, and payload; the id a consumer drops a second delivery by and the time the event
-- occurred are the database's. written_by tells a row the routine below wrote from one inserted.
CREATE TABLE outbox (
    id          uuid         NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
    type        varchar(255) NOT NULL,
    payload     jsonb        NOT NULL,
    occurred_at timestamptz  NOT NULL DEFAULT now(),
    written_by  varchar(32)  NOT NULL DEFAULT 'insert',
    -- The WAL insert position when the row was written: a begin message's is lower than the rows its
    -- transaction writes after it, which is what a change-data-capture reader relies on.
    lsn         pg_lsn       NOT NULL DEFAULT pg_current_wal_insert_lsn()
);

-- Two refusals the @outbox(on: ERROR) execution tests provoke with a marker no other row carries: a
-- message refused as it is written, and one the database refuses only at COMMIT, through a deferred
-- constraint trigger, which is how a field's COMMIT fails after every statement in it succeeded.
CREATE FUNCTION outbox_refuse_marked() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.payload ->> TG_ARGV[0] = TG_ARGV[1] THEN
        RAISE EXCEPTION 'outbox message refused: % is %', TG_ARGV[0], TG_ARGV[1] USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER outbox_refused_on_write BEFORE INSERT ON outbox
    FOR EACH ROW EXECUTE FUNCTION outbox_refuse_marked('title', 'outbox-failure-refused-on-write');

CREATE TRIGGER outbox_report_refused_on_write BEFORE INSERT ON outbox
    FOR EACH ROW EXECUTE FUNCTION outbox_refuse_marked('reported', 'outbox-failure-report-refused-on-write');

CREATE CONSTRAINT TRIGGER outbox_refused_at_commit AFTER INSERT ON outbox
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION outbox_refuse_marked('reported', 'outbox-failure-refused-at-commit');

-- Refuses a message whose refused key reads the alias refuse, so one test can have a message refused
-- under a marker of its own (OutboxBeginExecutionTest).
CREATE TRIGGER outbox_refused_by_alias BEFORE INSERT ON outbox
    FOR EACH ROW EXECUTE FUNCTION outbox_refuse_marked('refused', 'refuse');

-- A stored-routine outbox: the same event, reached through a function the application role may call
-- without being allowed to insert into the table.
CREATE OR REPLACE FUNCTION public.outbox_emit(
    p_type    varchar,
    p_payload jsonb
) RETURNS void
LANGUAGE sql
AS $$
    INSERT INTO outbox (type, payload, written_by) VALUES (p_type, p_payload, 'routine')
$$;

-- Outbox tables an @outbox is refused against. One has no id, so a consumer could not tell a message
-- delivered twice from two; the other is Debezium's layout, whose aggregatetype is NOT NULL with no
-- default and is not a role graphitron fills.
CREATE TABLE outbox_without_id (
    type    varchar(255) NOT NULL,
    payload jsonb        NOT NULL
);

CREATE TABLE outbox_debezium (
    id            uuid         NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
    aggregatetype varchar(255) NOT NULL,
    aggregateid   varchar(255) NOT NULL,
    type          varchar(255) NOT NULL,
    payload       jsonb        NOT NULL
);

-- A region and the period it was valid, as a register's county is: valid_period is a daterange,
-- which jOOQ's PostgreSQL extensions generate as LocalDateRange. A nesting field named like it reads
-- the parent's row, its fields computed from the range by @externalField methods, never read off
-- the range's Java value.
CREATE TABLE region (
    region_id    integer   NOT NULL PRIMARY KEY,
    name         text      NOT NULL,
    valid_period daterange NOT NULL
);

INSERT INTO region (region_id, name, valid_period) VALUES
    (1, 'Northern', daterange('2020-01-01', '2024-01-01')),
    (2, 'Western',  daterange('2024-01-01', '2100-01-01'));
