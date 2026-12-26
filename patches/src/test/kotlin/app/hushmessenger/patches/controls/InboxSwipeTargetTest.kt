package app.hushmessenger.patches.controls

import app.hushmessenger.patches.StockFixtureCache
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.*
import compat.InboxSwipeGraph
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.test.*
import org.junit.jupiter.api.Tag

@Tag("inbox348119480")
class InboxSwipeTargetTest {
    companion object {
        private val classes by lazy {
            val apk = Path.of(requireNotNull(System.getenv("HUSH_INBOX_APK")))
            val sha = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(apk).use { input ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    sha.update(buf, 0, n)
                }
            }
            assertEquals(InboxSwipeGraph.SHA, sha.digest().joinToString("") { "%02x".format(it) })
            StockFixtureCache.classes(apk)
        }
        private val index by lazy { classes.associateBy { it.type } }
        private val plan by lazy { findInboxSwipe(classes, "348119480") }
    }

    private fun Method.code() = implementation!!.instructions.toList()
    private fun Instruction.ref() = (this as? ReferenceInstruction)?.reference.toString()

    @Test fun s1UniqueGraphAndAdversarialFixtures() {
        assertEquals(ExpectedTotals.INBOX_TARGET_HOOKS, plan.hooks.size)
        assertEquals(InboxSwipeGraph.EXPECTED, plan.hooks.map { it.hookId() })
        assertEquals(InboxSwipeGraph.EXPECTED, InboxSwipeGraph.find(classes).hooks.map { it.hookId() })
        for (version in controlProfiles.keys - 348119480)
            assertFailsWith<PatchException> { findInboxSwipe(classes, version.toString()) }
        val slice = classes.filter { it.type in setOf("LX/3AK;", "LX/3IN;", "LX/3Ii;", "LX/4a9;", "LX/4a6;",
            "LX/4Ar;", "LX/24p;", "LX/1Cr;", "LX/Vlv;",
            "LX/2lT;", "LX/2si;", "LX/2sk;", "LX/7CN;", "LX/7Yt;", "LX/TQM;", "LX/TQL;", "LX/3Ck;", "LX/Dpo;") }
        assertEquals(8, findInboxSwipe(slice, "348119480").hooks.size)
        fun reject(input: List<ClassDef>) {
            assertFailsWith<PatchException> { findInboxSwipe(input, "348119480") }
            assertFailsWith<IllegalArgumentException> { InboxSwipeGraph.find(input) }
        }
        reject(slice + slice.first())
        for (type in listOf("LX/4Ar;", "LX/24p;", "LX/1Cr;", "LX/Vlv;", "LX/2sk;"))
            reject(slice.filterNot { it.type == type })
        for ((role, m) in plan.hooks.withIndex()) {
            val owner = index.getValue(m.definingClass)
            fun mutate(at: Int, replacement: String) {
                val copy = MutableMethod(m)
                copy.replaceInstruction(at, replacement)
                val other = owner.methods.filter { it.hookId() != m.hookId() }
                reject((slice - owner) + fixtureClass(owner.type, other + copy, superclass = owner.superclass!!))
            }
            val at = when (role) {
                0 -> plan.master - 4
                1, 2 -> m.code().indexOfFirst { "->A0J:" in it.ref() }
                3 -> m.code().indexOfFirst { "->A0B(F)" in it.ref() }
                4, 6 -> m.code().indexOfFirst { it.ref() == InboxSwipeGraph.GATE }
                5 -> m.code().indexOfFirst { "->max(FF)" in it.ref() }
                else -> plan.click - 1
            }
            mutate(at, "nop")
            if (role == 0) {
                mutate(plan.model - 1, "invoke-direct {v0, v5, v1}, LX/2se;-><init>(Ljava/util/List;Ljava/util/List;)V")
                mutate(plan.save, "move-object/from16 v19, v0")
                mutate(plan.mark + 1, "invoke-static {v7}, LX/2XQ;->other(Ljava/lang/Object;)Z")
                mutate(plan.master - 1, "move-result v1")
            }
            if (role == 6) mutate(plan.full, "invoke-interface {v0, v1}, LX/8Bw;->other(Ljava/lang/Integer;)Z")
        }
    }

    private fun verify(m: Method) {
        val impl = m.implementation!!
        val code = m.code()
        val pc = code.runningFold(0) { n, i -> n+i.codeUnits }
        val starts = pc.dropLast(1).toSet()
        for ((n,i) in code.withIndex()) {
            val regs = i.invokeArgs() + listOfNotNull((i as? OneRegisterInstruction)?.registerA,
                (i as? TwoRegisterInstruction)?.registerB, (i as? ThreeRegisterInstruction)?.registerC)
            assertTrue(regs.all { it in 0 until impl.registerCount }, "${m.hookId()} $n $regs")
            if (i is OffsetInstruction) {
                val target = pc[n]+i.codeOffset
                assertTrue(target in starts)
                val payload = code[pc.indexOf(target)] as? SwitchPayload
                payload?.switchElements?.forEach { assertTrue(pc[n] + it.offset in starts) }
            }
            if (i.opcode.name.startsWith("MOVE_RESULT")) assertTrue(code[n-1].opcode.name.startsWith("INVOKE")
                || code[n-1].opcode.name.startsWith("FILLED_NEW_ARRAY"))
        }
        for (t in impl.tryBlocks) {
            assertTrue(t.startCodeAddress in starts && t.startCodeAddress + t.codeUnitCount in pc)
            t.exceptionHandlers.forEach { assertTrue(it.handlerCodeAddress in starts) }
        }
    }

    @Test fun s2BothOrdersAndNeither() {
        val home = findTabSwipe(classes).single()
        assertEquals(PROFILE_348119480.hooks.getValue(TAB_SWIPE).single(), home.hookId())
        val route = resolveTabSwipe(home) { index[it] }
        for (order in listOf(emptyList(), listOf(INBOX_SWIPE), listOf(TAB_SWIPE),
            listOf(INBOX_SWIPE, TAB_SWIPE), listOf(TAB_SWIPE, INBOX_SWIPE))) {
            val view = MutableMethod(home)
            val stub = tabSwipeRouteMethod()
            val edits = plan.hooks.map { MutableMethod(it) }
            for (key in order) {
                if (key == INBOX_SWIPE) injectInboxSwipe(plan, edits)
                view.injectTabSwipe()
                stub.ensureTabSwipeRoute(route)
            }
            val count = if (order.isEmpty()) 0 else 1
            assertEquals(count, view.code().count { it.ref() == TAB_SWIPE_WRAP })
            assertEquals(count, stub.code().count { it.ref() == route.toString() })
            verify(view)
            for ((n,m) in edits.withIndex()) {
                verify(m)
                assertEquals(plan.hooks[n].implementation!!.tryBlocks.size, m.implementation!!.tryBlocks.size)
                val calls = m.code().count { it.ref().startsWith(SWIPE_HOST) }
                assertEquals(if (INBOX_SWIPE in order) listOf(2,3,1,1,3,1,2,1)[n] else 0, calls, m.hookId())
                if (n == 6 && INBOX_SWIPE in order) {
                    val code = m.code()
                    val start = code.indexOfFirst { it.ref().startsWith("$SWIPE_HOST->opening(") }
                    assertEquals(Opcode.IF_NEZ, code[start-6].opcode)
                    assertEquals(Opcode.IF_EQZ, code[start-5].opcode)
                    val pc = code.runningFold(0) { addr, i -> addr + i.codeUnits }
                    fun target(i: Int) = pc.indexOf(pc[i] + (code[i] as OffsetInstruction).codeOffset)
                    assertEquals(target(start-6),target(start-5))
                    assertEquals(target(start-6),target(start+2))
                    assertTrue(code.drop(target(start-6)).any { it.ref().startsWith("LX/7Yt;->A08(") })
                }
                if (n == 4 && INBOX_SWIPE in order) {
                    val code = m.code()
                    val drag = code.indexOfFirst { it.ref() == "$SWIPE_HOST->drag(Landroid/view/View;)Z" }
                    assertTrue(code[drag-1].ref().endsWith("7Yt;->A02()V"))
                    assertEquals(Opcode.IF_NEZ, code[drag+2].opcode)
                    val pc = code.runningFold(0) { addr, i -> addr + i.codeUnits }
                    val target = pc.indexOf(pc[drag+2] + (code[drag+2] as OffsetInstruction).codeOffset)
                    assertTrue(code[target-1].ref().startsWith("LX/06V;->A0A("))
                    assertTrue(code[target+1].opcode == Opcode.GOTO)
                    assertTrue(code.subList(drag, target).any { it.ref().startsWith("LX/7Yt;->A08(") })
                    assertEquals(1, code.count { it.ref().startsWith("$SWIPE_HOST->touch(") })
                    val touch = code.indexOfFirst { it.ref().startsWith("$SWIPE_HOST->touch(") }
                    assertTrue(code[touch-2].ref().endsWith("MotionEvent;->getAction()I"))
                    assertEquals(Opcode.MOVE_RESULT, code[touch+1].opcode)
                    assertEquals(2, (code[touch+1] as OneRegisterInstruction).registerA)
                    assertEquals(Opcode.IF_EQ, code[touch+4].opcode)
                    assertEquals(3, (code[touch+7] as NarrowLiteralInstruction).narrowLiteral)
                    assertEquals(Opcode.IF_NE, code[touch+8].opcode)
                    assertEquals("LX/7Yt;->A09(Z)V", code[touch+9].ref())
                    assertEquals(5, (code[touch+9] as FiveRegisterInstruction).registerD)
                    val finish = code.indexOfFirst { it.ref().startsWith("$SWIPE_HOST->finishRelease(") }
                    assertEquals("LX/7Yt;->A09(Z)V", code[finish-1].ref())
                    assertEquals(6, (code[finish-1] as FiveRegisterInstruction).registerD)
                    assertEquals(Opcode.GOTO, code[finish+1].opcode)
                }
            }
            if (order.isNotEmpty()) assertFailsWith<PatchException> { stub.ensureTabSwipeRoute(route.copy(config="wrong")) }
        }
    }

    @Test fun s2TypedBridges() {
        for (bridge in swipeBridges) {
            val stub = fixtureMethod(bridge.id, when (bridge.result) {
                "V" -> "return-void"
                "Ljava/lang/Object;" -> "const/4 v0, 0x0\nreturn-object v0"
                else -> "const/4 v0, 0x0\nreturn v0"
            }, flags=AccessFlags.STATIC.value)
            val built = bridge.build(stub)
            checkSwipeBridge(built) { index[it] }
            verify(built)
        }
    }

    /** Same shared mutable-method semantics as the native release replay, with one SHA-pinned input. */
    @Test fun s2SharedHookInjectionReplayOn348119480() {
        val previous = activeProfile
        try {
            activeProfile = controlProfileFor("348119480")
            val found = findControls(classes)
            validateControls(found)
            assertEquals(ExpectedTotals.HOOKS_591, found.values.sumOf { it.size })
            assertEquals(ExpectedTotals.REPLAYED_CONTROLS, controlHooks.size)
            val writes = HashMap<String,MutableMethod>()
            for ((key, hooks) in controlHooks) {
                if (key == COMMUNITY_INBOX) continue // Own multi-class contract, as in HookInjectionReplayTest.
                validateControls(found, hooks)
                val methods = hooks.associateWith { hook -> found.getValue(hook).map { original ->
                    writes.getOrPut(original.hookId()) { MutableMethod(original) }
                } }
                if (key == "bubbles") {
                    val keyboard = methods.getValue(BUBBLE_KEYBOARD).single()
                    keyboard.validateBubbleKeyboard()
                    injectNativeBubbles(methods.getValue("bubbles").single(), methods.getValue("bubble_mode").single(),
                        nativeBubbleRoutesMethod(), true)
                    keyboard.injectBubbleKeyboard()
                } else injectControl(key, methods)
            }
            val home = found.getValue(TAB_SWIPE).single()
            val view = writes.getValue(home.hookId())
            view.injectTabSwipe()
            assertEquals(1, view.code().count { it.ref() == TAB_SWIPE_WRAP })
            val edits = plan.hooks.map { original -> writes.getOrPut(original.hookId()) { MutableMethod(original) } }
            injectInboxSwipe(plan, edits)
            edits.forEach { verify(it) }
        } finally {
            resetDiscovery()
            activeProfile = previous
        }
    }
}
