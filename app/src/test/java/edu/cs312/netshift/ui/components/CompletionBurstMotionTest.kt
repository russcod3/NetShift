package edu.cs312.netshift.ui.components

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CompletionBurstMotionTest {
    companion object {
        private val scene by lazy {
            val source = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
                .map { File(it, "app/src/main/res/raw/completion_burst.json") }.first { it.isFile }
            BurstScene.fromJson(source.readText())
        }
    }

    @Test fun allOriginalParticlesAndAssetsAreRepresented() {
        assertEquals(100, scene.nodes.count { it.isParticle })
        assertEquals(36, scene.nodes.mapNotNull { it.asset }.toSet().size)
        assertEquals(113, scene.nodes.size)
        assertEquals(7_000, scene.durationMs)
    }

    @Test fun particlePlaybackPreservesTheExportedPositionsAndLinearInterpolation() {
        val particle = scene.nodes.single { it.name == "Confetti 0" }
        assertEquals(112.080734f, particle.value("x", 1465.03f, 0f), .002f)
        assertEquals(-90.068642f, particle.value("y", 1465.03f, 0f), .002f)
        assertEquals((112.080734f + 215.492569f) / 2f, particle.value("x", 1500.03f, 0f), .002f)
    }

    @Test fun theSuccessDiscKeepsTheReferencesEaseOutAndOvershoot() {
        val disc = scene.nodes.single { it.name == "Disc" }
        assertEquals(1.18f, disc.value("scale", 1480.01f, 0f), .001f)
        assertTrue(disc.value("scale", 1385.02f, 0f) > 1f)
    }

    @Test fun aFinishedBurstHoldsTheSuccessCheckAndHasNoRemainingParticles() {
        val disc = scene.nodes.single { it.name == "Disc" }
        val check = scene.nodes.single { it.name == "Check" }
        assertEquals(1f, disc.value("scale", scene.timeFor(disc, 7_000f), 0f), .001f)
        assertEquals(1f, check.value("trim", scene.timeFor(check, 7_000f), 0f), .001f)
        assertTrue(scene.nodes.filter { it.isParticle }.all { it.value("alpha", 7_000f, 1f) == 0f })
    }
}
