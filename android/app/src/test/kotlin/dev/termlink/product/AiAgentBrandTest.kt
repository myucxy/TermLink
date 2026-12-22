package dev.termlink.product

import org.junit.Assert.*
import org.junit.Test

class AiAgentBrandTest {
    @Test fun everyBrandDisplayNameResolvesBackToItsOwnIcon() {
        assertEquals(
            setOf("codex", "claude", "zcode", "grok", "opencode", "agy", "gemini", "copilot", "qwen", "kimi", "cursor", "kiro"),
            aiAgentBrands.keys
        )
        assertEquals(aiAgentBrands.size, aiAgentBrands.values.map { it.icon }.toSet().size)
        aiAgentBrands.forEach { (id, brand) ->
            assertEquals(id, aiAgentId(brand.name))
            assertEquals(id, aiAgentId("", "  ${brand.name.uppercase()}  "))
            assertEquals(brand.name, aiAgentName(brand.name))
            assertEquals(brand, aiAgentBrands[aiAgentId(brand.name)])
        }
    }

    @Test fun knownAliasesResolveWithoutMisbrandingAnUnknownAgent() {
        mapOf(
            "grok-build" to "grok", "Grok Build" to "grok", "open-code" to "opencode",
            "Open Code" to "opencode", "Claude-Code" to "claude",
            "Antigravity" to "agy", "antigravity-cli" to "agy",
            "Gemini CLI" to "gemini", "gemini-cli" to "gemini",
            "GitHub Copilot" to "copilot", "github-copilot" to "copilot",
            "Qwen Code" to "qwen", "qwen-code" to "qwen",
            "Kimi CLI" to "kimi", "kimi-code" to "kimi",
            "Cursor Agent" to "cursor", "cursor-agent" to "cursor",
            "Kiro CLI" to "kiro", "kiro-cli" to "kiro"
        ).forEach { (alias, id) ->
            assertEquals(id, aiAgentId(alias))
        }
        assertEquals("future-agent", aiAgentId("future-agent"))
        assertNull(aiAgentBrands[aiAgentId("future-agent")])
        assertEquals("AI", aiAgentName(""))
    }
}
