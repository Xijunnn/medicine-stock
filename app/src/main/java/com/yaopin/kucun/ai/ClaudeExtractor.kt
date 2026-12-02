package com.yaopin.kucun.ai

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Duration

/** A product the model may pick from. */
data class CatalogItem(val id: Long, val name: String, val spec: String, val unit: String, val aliases: String, val stock: Int)

data class ImageInput(val base64: String, val mediaType: String)

@Serializable
data class ExtractedItem(
    /** Catalog id, or -1 when no catalog product matches. */
    val product_id: Long,
    /** The wording used in the chat, kept so the user can see what was matched. */
    val product_text: String,
    val quantity: Int,
)

@Serializable
data class Extraction(
    val customer: String,
    val items: List<ExtractedItem>,
    val note: String,
)

class AiException(message: String) : Exception(message)

class ClaudeExtractor(
    private val apiKey: String,
    private val model: String,
    private val baseUrl: String? = null,
) {

    private val client: AnthropicClient by lazy {
        AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .apply { if (baseUrl != null) baseUrl(baseUrl) }
            .timeout(Duration.ofSeconds(120))
            .maxRetries(2)
            .build()
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Blocking network call; run on Dispatchers.IO. */
    fun extract(chatText: String, images: List<ImageInput>, catalog: List<CatalogItem>): Extraction {
        if (apiKey.isBlank()) throw AiException("请先在“设置”里填写 Claude API Key")
        if (chatText.isBlank() && images.isEmpty()) throw AiException("请粘贴聊天内容或选择截图")

        val catalogText = buildString {
            appendLine("id\t名称\t规格\t单位\t别名\t当前库存")
            catalog.forEach { appendLine("${it.id}\t${it.name}\t${it.spec}\t${it.unit}\t${it.aliases}\t${it.stock}") }
        }

        val blocks = mutableListOf<ContentBlockParam>()
        images.forEach { img ->
            blocks += ContentBlockParam.ofImage(
                Base64ImageSource.builder()
                    .data(img.base64)
                    .mediaType(
                        when (img.mediaType) {
                            "image/png" -> Base64ImageSource.MediaType.IMAGE_PNG
                            "image/webp" -> Base64ImageSource.MediaType.IMAGE_WEBP
                            "image/gif" -> Base64ImageSource.MediaType.IMAGE_GIF
                            else -> Base64ImageSource.MediaType.IMAGE_JPEG
                        }
                    )
                    .build()
            )
        }
        blocks += ContentBlockParam.ofText(
            buildString {
                appendLine("<商品目录>")
                append(catalogText)
                appendLine("</商品目录>")
                if (chatText.isNotBlank()) {
                    appendLine("<聊天内容>")
                    appendLine(chatText.trim())
                    appendLine("</聊天内容>")
                }
                if (images.isNotEmpty()) appendLine("上面的图片是微信聊天截图。")
                append("请找出这次客户要买（需要出库）的药品和数量。")
            }
        )

        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(8000L)
            .system(SYSTEM_PROMPT)
            .outputConfig(
                OutputConfig.builder()
                    .format(JsonOutputFormat.builder().schema(schema()).build())
                    .build()
            )
            .addUserMessageOfContentBlockParams(blocks)
            .build()

        val response = try {
            client.messages().create(params)
        } catch (e: UnauthorizedException) {
            throw AiException("API Key 无效，请在“设置”里检查")
        } catch (e: PermissionDeniedException) {
            throw AiException("API Key 没有权限使用该模型：${e.message}")
        } catch (e: RateLimitException) {
            throw AiException("请求太频繁或额度不足，请稍后再试")
        } catch (e: AnthropicServiceException) {
            throw AiException("AI 服务出错（${e.statusCode()}）：${e.message}")
        } catch (e: AnthropicIoException) {
            throw AiException("网络连接失败，请检查网络：${e.message}")
        }

        val stop = response.stopReason().orElse(null)
        if (stop == StopReason.REFUSAL) throw AiException("AI 无法处理这段内容，请手动录入")
        if (stop == StopReason.MAX_TOKENS) throw AiException("内容太长，AI 没有完成识别，请缩短后重试")

        val text = response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
        return try {
            json.decodeFromString(Extraction.serializer(), text)
        } catch (e: Exception) {
            throw AiException("无法解析 AI 的结果，请重试或手动录入")
        }
    }

    private fun schema(): JsonOutputFormat.Schema {
        val item = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "product_id" to mapOf("type" to "integer", "description" to "商品目录中的 id；目录里没有对应商品时为 -1"),
                "product_text" to mapOf("type" to "string", "description" to "聊天里对这个药品的原始说法"),
                "quantity" to mapOf("type" to "integer", "description" to "数量，按目录中的单位计"),
            ),
            "required" to listOf("product_id", "product_text", "quantity"),
            "additionalProperties" to false,
        )
        return JsonOutputFormat.Schema.builder()
            .putAdditionalProperty("type", JsonValue.from("object"))
            .putAdditionalProperty(
                "properties",
                JsonValue.from(
                    mapOf(
                        "customer" to mapOf("type" to "string", "description" to "客户的微信昵称或称呼；看不出来时为空字符串"),
                        "items" to mapOf("type" to "array", "items" to item),
                        "note" to mapOf("type" to "string", "description" to "需要提醒卖家的事项（如地址、不确定的地方）；没有则为空字符串"),
                    )
                )
            )
            .putAdditionalProperty("required", JsonValue.from(listOf("customer", "items", "note")))
            .putAdditionalProperty("additionalProperties", JsonValue.from(false))
            .build()
    }

    companion object {
        private val SYSTEM_PROMPT = """
            你帮助一位通过个人微信卖药的卖家记录出库。你会收到他的商品目录，以及他和客户的聊天文字或聊天截图。
            找出客户这次确定要买的药品和数量，把每个药品对应到商品目录里的 id。

            规则：
            - 只记录客户确定购买的药品。只是询问价格、库存或功效而没有下单的，不要记录。
            - 同一个药品在聊天里多次出现时，按最终确认的数量记录一次。
            - 截图中右侧绿色气泡通常是卖家，左侧白色气泡是客户。
            - 数量按目录中的单位计算。客户说“两盒”就是 2；说“一个疗程”等无法换算的说法时，在 note 里说明，并按最可能的数量填写。
            - 药名可能是简称、俗称、品牌名或有错别字，请结合规格和别名判断。确实找不到对应商品时 product_id 填 -1。
            - customer 填客户的微信昵称或称呼（截图顶部的名字通常就是客户）。
        """.trimIndent()
    }
}
