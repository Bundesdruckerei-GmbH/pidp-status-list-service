/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.data

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.cause
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNull
import assertk.assertions.isNotNull
import assertk.assertions.isTrue
import com.ninjasquad.springmockk.MockkSpyBean
import de.bdr.statuslist.config.AppConfiguration
import de.bdr.statuslist.config.PostgreSqlConfiguration
import de.bdr.statuslist.config.TransactionalAop
import de.bdr.statuslist.stats.LoggingStatsService
import io.mockk.Runs
import io.mockk.andThenJust
import io.mockk.clearAllMocks
import io.mockk.every
import io.mockk.verify
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.time.temporal.ChronoUnit.DAYS
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.postgresql.util.PSQLException
import org.postgresql.util.PSQLState
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.context.annotation.Import
import org.springframework.dao.CannotAcquireLockException
import org.springframework.retry.support.RetryTemplateBuilder
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate

@DataJdbcTest(properties = ["spring.profiles.include=docker"])
@EnabledIfSystemProperty(named = "spring.profiles.active", matches = "postgres")
@Import(
    PostgreSqlStorage::class,
    PoolAdapter::class,
    ListAdapter::class,
    ListIndexAdapter::class,
    LoggingStatsService::class,
    PostgreSqlConfiguration::class,
    TransactionalAop::class,
)
@EnableConfigurationProperties(AppConfiguration::class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PostgreSqlStorageIT {

    @Autowired private lateinit var transactionTemplate: TransactionTemplate

    @Autowired private lateinit var storage: PostgreSqlStorage

    @MockkSpyBean private lateinit var listAdapter: ListAdapter

    @MockkSpyBean private lateinit var listIndexAdapter: ListIndexAdapter

    @AfterEach
    fun tearDown() {
        clearAllMocks()
        transactionTemplate.isolationLevel = Isolation.DEFAULT.value()
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should verify that only one transaction can obtain precreation lock`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val pool = storage.newPoolOf("test")
        pool.createOrVerifyPool(Storage.PoolConfig(1, 128))

        val lock = ReentrantLock()
        val condition = lock.newCondition()
        var t1LockObtained: Boolean? = null
        var t2LockObtained: Boolean? = null

        val t1 = thread {
            lock.withLock {
                condition.await() // wait for t2 to obtain precreation lock
                transactionTemplate.execute {
                    val precreationLock = pool.obtainPrecreationLock()
                    t1LockObtained = precreationLock != null
                }
                condition.signal()
            }
        }
        val t2 = thread {
            lock.withLock {
                transactionTemplate.execute {
                    val precreationLock = pool.obtainPrecreationLock()
                    t2LockObtained = precreationLock != null
                    condition.signal()
                    condition.await() // keeps the precreation lock until t1 has finished
                }
            }
        }

        t1.join(1000)
        t2.join(1000)
        assertThat(t1LockObtained).isNotNull().isFalse()
        assertThat(t2LockObtained).isNotNull().isTrue()
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should trigger serialization error`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val originalRetryTemplate = ReflectionTestUtils.getField(storage, "retryTemplate")
        ReflectionTestUtils.setField(
            storage,
            "retryTemplate",
            RetryTemplateBuilder()
                .maxAttempts(1)
                .retryOn(PSQLException::class.java)
                .traversingCauses()
                .build(),
        )

        val list = initList()
        val lock = ReentrantLock()
        val condition = lock.newCondition()
        var throwable: Throwable? = null
        transactionTemplate.isolationLevel = Isolation.REPEATABLE_READ.value()

        val t1 = thread {
            transactionTemplate.execute {
                lock.withLock { condition.await() }
                list.updateStatus(1, 1)
                lock.withLock { condition.signal() }
            }
        }
        val t2 = thread {
            transactionTemplate.execute {
                list.updateStatus(2, 1)
                lock.withLock {
                    condition.signal()
                    condition.await(200, TimeUnit.MILLISECONDS)
                }
            }
        }

        t1.setUncaughtExceptionHandler { _, e -> throwable = e }

        t1.join(1000)
        t2.join(1000)

        assertThat(throwable).isNotNull().cause().isNotNull().isInstanceOf(PSQLException::class)
        throwable?.printStackTrace()

        ReflectionTestUtils.setField(storage, "retryTemplate", originalRetryTemplate)
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should retry on serialization error`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val list = initList()

        every { listAdapter.updateDataAndVersion(any(), any(), any(), any(), any()) }
            .throws(
                CannotAcquireLockException("", PSQLException("", PSQLState.SERIALIZATION_FAILURE))
            )
            .andThenJust(Runs)

        list.updateStatus(3, 1)

        verify(exactly = 2) { listAdapter.updateDataAndVersion(any(), any(), any(), any(), any()) }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should verify that transaction is rolled back on exception`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val pool = storage.newPoolOf("test")
        pool.createOrVerifyPool(Storage.PoolConfig(1, 128))
        val initialSize = pool.allListUris().toList().size

        every { listIndexAdapter.saveIndices(any(), any()) }.throws(IllegalArgumentException())

        assertFailure {
            transactionTemplate.execute {
                pool.createList()
            }
        }.isInstanceOf(IllegalArgumentException::class)
        assertThat(pool.allListUris().toList().size).isEqualTo(initialSize)
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should return null expiration when never set`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val (_, list) = createFreshList()

        val config = list.config(allowCache = false)

        assertThat(config.expiration).isNull()
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should persist expiration to database`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val (listUri, list) = createFreshList()
        // PostgreSQL TIMESTAMP WITH TIME ZONE has microsecond precision and rounds on store,
        // so truncate the input to microseconds up-front to avoid a rounding mismatch.
        val expiration = Instant.now().plus(90, DAYS).truncatedTo(ChronoUnit.MICROS)

        storage.updateExpirationForLists(setOf(listUri), expiration)

        val config = list.config(allowCache = false)
        assertThat(config.expiration).isNotNull()
        assertThat(config.expiration!!).isEqualTo(expiration)
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should allow extending expiration`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val (listUri, list) = createFreshList()
        val shortExpiration = Instant.now().plus(10, DAYS)
        val longExpiration = Instant.now().plus(90, DAYS)

        storage.updateExpirationForLists(setOf(listUri), shortExpiration)
        storage.updateExpirationForLists(setOf(listUri), longExpiration)

        val config = list.config(allowCache = false)
        assertThat(config.expiration!!).isGreaterThanOrEqualTo(longExpiration.minusSeconds(1))
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should not allow shortening expiration due to where clause`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val (listUri, list) = createFreshList()
        val longExpiration = Instant.now().plus(90, DAYS)
        val shortExpiration = Instant.now().plus(10, DAYS)

        storage.updateExpirationForLists(setOf(listUri), longExpiration)

        // The WHERE clause silently skips this update (no matching row), no exception is thrown
        storage.updateExpirationForLists(setOf(listUri), shortExpiration)

        val config = list.config(allowCache = false)
        // Expiration must still be the long one – the WHERE clause blocked the shortening
        assertThat(config.expiration!!).isGreaterThanOrEqualTo(longExpiration.minusSeconds(1))
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun `should apply expiration to multiple lists and keep the max value`() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()

        val (listUri1, list1) = createFreshList()
        val (listUri2, list2) = createFreshList()
        val listUris = setOf(listUri1, listUri2)

        val baseExpiration = Instant.now().plus(90, DAYS).truncatedTo(ChronoUnit.MICROS)
        val longerExpiration = Instant.now().plus(180, DAYS).truncatedTo(ChronoUnit.MICROS)
        val shorterExpiration = Instant.now().plus(10, DAYS).truncatedTo(ChronoUnit.MICROS)

        // Set a longerExpiration for list1
        storage.updateExpirationForLists(setOf(listUri1), longerExpiration)

        // Set a shorterExpiration for list
        storage.updateExpirationForLists(setOf(listUri2), shorterExpiration)

        // Try to set baseExpiration for both lists
        storage.updateExpirationForLists(listUris, baseExpiration)

        // list1 must retain the longer (180d) expiration
        val config1 = list1.config(allowCache = false)
        // list2 must retain the base (90d) expiration
        val config2 = list2.config(allowCache = false)
        assertThat(config1.expiration!!).isGreaterThanOrEqualTo(longerExpiration.minusSeconds(1))
        assertThat(config2.expiration!!).isGreaterThanOrEqualTo(baseExpiration.minusSeconds(1))
    }

    private fun initList(): Storage.List {
        val pool = storage.newPoolOf("test")
        pool.createOrVerifyPool(Storage.PoolConfig(1, 128))
        if (pool.currentLists().isEmpty()) {
            pool.createList()
        }
        return storage.newListOf(pool.currentLists().first())
    }

    private fun createFreshList(): Pair<String, Storage.List> {
        val pool = storage.newPoolOf("test2")
        pool.createOrVerifyPool(Storage.PoolConfig(1, 128))
        val (listUri, _) = pool.createList()
        return listUri to storage.newListOf(listUri)
    }
}
