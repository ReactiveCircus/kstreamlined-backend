package io.github.reactivecircus.kstreamlined.backend.datafetcher

import com.netflix.graphql.dgs.DgsQueryExecutor
import graphql.GraphqlErrorException
import io.github.reactivecircus.kstreamlined.backend.TestKSConfiguration
import io.github.reactivecircus.kstreamlined.backend.datafetcher.scalar.InstantScalar
import io.github.reactivecircus.kstreamlined.backend.service.DummyKotlinBlogTldr
import io.github.reactivecircus.kstreamlined.backend.service.FakeKotlinBlogTldrService
import io.github.reactivecircus.kstreamlined.backend.service.KotlinBlogTldrBackfillResult
import io.github.reactivecircus.kstreamlined.backend.service.KotlinBlogTldrService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ContextConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@SpringBootTest(classes = [KotlinBlogTldrDataFetcher::class, InstantScalar::class])
@EnableAutoConfiguration
@ContextConfiguration(classes = [TestKSConfiguration::class])
class KotlinBlogTldrDataFetcherTest {
    @Autowired
    private lateinit var dgsQueryExecutor: DgsQueryExecutor

    @Autowired
    private lateinit var kotlinBlogTldrService: KotlinBlogTldrService

    private val articleId = "https://blog.jetbrains.com/?post_type=kotlin&p=12345"

    private val kotlinBlogTldrQuery = $$"""
        |query KotlinBlogTldr($id: ID!) {
        |  kotlinBlogTldr(id: $id) {
        |    id
        |    content
        |    model
        |    generatedAt
        |  }
        |}
    """.trimMargin()

    private val generateKotlinBlogTldrMutation = $$"""
        |mutation GenerateKotlinBlogTldr($id: ID!, $persist: Boolean! = false) {
        |  generateKotlinBlogTldr(id: $id, persist: $persist) {
        |    id
        |    content
        |    model
        |    generatedAt
        |  }
        |}
    """.trimMargin()

    private val backfillKotlinBlogTldrsMutation = """
        |mutation Backfill {
        |  backfillKotlinBlogTldrs {
        |    generatedCount
        |    failedIds
        |  }
        |}
    """.trimMargin()

    @Test
    fun `kotlinBlogTldr(id) query returns expected TLDR when operation succeeds`() {
        var requestedId: String? = null
        (kotlinBlogTldrService as FakeKotlinBlogTldrService).nextKotlinBlogTldrResponse = { id ->
            requestedId = id
            DummyKotlinBlogTldr
        }

        val context = dgsQueryExecutor.executeAndGetDocumentContext(
            kotlinBlogTldrQuery,
            mapOf("id" to articleId),
        )

        assertEquals(articleId, requestedId)
        assertEquals(articleId, context.read("data.kotlinBlogTldr.id"))
        assertEquals(DummyKotlinBlogTldr.output, context.read("data.kotlinBlogTldr.content"))
        assertEquals(DummyKotlinBlogTldr.model, context.read("data.kotlinBlogTldr.model"))
        assertEquals(DummyKotlinBlogTldr.generatedAt.toString(), context.read("data.kotlinBlogTldr.generatedAt"))
    }

    @Test
    fun `kotlinBlogTldr(id) query returns error response when content is unavailable`() {
        (kotlinBlogTldrService as FakeKotlinBlogTldrService).nextKotlinBlogTldrResponse = {
            error("Kotlin Blog content not found for article: $it.")
        }

        val result = dgsQueryExecutor.execute(kotlinBlogTldrQuery, mapOf("id" to articleId))

        assertEquals(1, result.errors.size)
        assertEquals("INTERNAL", result.errors[0].extensions?.get("errorType"))
        assertNull(result.getData<Map<String, Any?>>())
    }

    @Test
    fun `kotlinBlogTldr(id) query returns error response when loading fails`() {
        (kotlinBlogTldrService as FakeKotlinBlogTldrService).nextKotlinBlogTldrResponse = {
            throw GraphqlErrorException.newErrorException().build()
        }

        val result = dgsQueryExecutor.execute(kotlinBlogTldrQuery, mapOf("id" to articleId))

        assertEquals("INTERNAL", result.errors[0].extensions?.get("errorType"))
    }

    @Test
    fun `generateKotlinBlogTldr mutation returns expected TLDR when operation succeeds`() {
        for (persist in listOf(false, true)) {
            var requestedId: String? = null
            var requestedPersist: Boolean? = null
            (kotlinBlogTldrService as FakeKotlinBlogTldrService).nextGenerateKotlinBlogTldrResponse =
                { id, save ->
                    requestedId = id
                    requestedPersist = save
                    DummyKotlinBlogTldr
                }

            val context = dgsQueryExecutor.executeAndGetDocumentContext(
                generateKotlinBlogTldrMutation,
                mapOf("id" to articleId, "persist" to persist),
            )

            assertEquals(articleId, requestedId)
            assertEquals(persist, requestedPersist)
            assertEquals(articleId, context.read("data.generateKotlinBlogTldr.id"))
            assertEquals(DummyKotlinBlogTldr.output, context.read("data.generateKotlinBlogTldr.content"))
            assertEquals(DummyKotlinBlogTldr.model, context.read("data.generateKotlinBlogTldr.model"))
            assertEquals(
                DummyKotlinBlogTldr.generatedAt.toString(),
                context.read("data.generateKotlinBlogTldr.generatedAt"),
            )
        }
    }

    @Test
    fun `generateKotlinBlogTldr mutation returns error response when generation fails`() {
        (kotlinBlogTldrService as FakeKotlinBlogTldrService).nextGenerateKotlinBlogTldrResponse = { _, _ ->
            throw GraphqlErrorException.newErrorException().build()
        }

        val result = dgsQueryExecutor.execute(generateKotlinBlogTldrMutation, mapOf("id" to articleId))

        assertEquals("INTERNAL", result.errors[0].extensions?.get("errorType"))
    }

    @Test
    fun `backfillKotlinBlogTldrs mutation returns expected result when operation succeeds`() {
        (kotlinBlogTldrService as FakeKotlinBlogTldrService).nextBackfillKotlinBlogTldrsResponse = {
            KotlinBlogTldrBackfillResult(2, listOf("id1", "id2"))
        }

        val context = dgsQueryExecutor.executeAndGetDocumentContext(backfillKotlinBlogTldrsMutation)

        assertEquals(2, context.read("data.backfillKotlinBlogTldrs.generatedCount"))
        assertEquals(listOf("id1", "id2"), context.read("data.backfillKotlinBlogTldrs.failedIds"))
    }

    @Test
    fun `backfillKotlinBlogTldrs mutation returns error response when operation fails`() {
        (kotlinBlogTldrService as FakeKotlinBlogTldrService).nextBackfillKotlinBlogTldrsResponse = {
            throw GraphqlErrorException.newErrorException().build()
        }

        val result = dgsQueryExecutor.execute(backfillKotlinBlogTldrsMutation)

        assertEquals("INTERNAL", result.errors[0].extensions?.get("errorType"))
    }
}
