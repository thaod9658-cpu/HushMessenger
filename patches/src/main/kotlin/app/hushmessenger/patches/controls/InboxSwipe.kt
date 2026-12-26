package app.hushmessenger.patches.controls

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import compat.InboxSwipeGraph

internal const val INBOX_SWIPE = "inbox_swipe_ios"
internal const val SWIPE_HOST = "Lapp/hushmessenger/extension/InboxSwipe;"
private const val OBJ = "Ljava/lang/Object;"
private const val VIEW = "Landroid/view/View;"
private const val EVENT = "Landroid/view/MotionEvent;"
private const val LIST = "Ljava/util/List;"
private const val SUMMARY = "Lcom/facebook/messaging/model/threads/ThreadSummary;"
private const val THREAD = "Lcom/facebook/messaging/model/threadkey/ThreadKey;"
private const val SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"
private const val RV = "Landroidx/recyclerview/widget/RecyclerView;"
private const val FN = "Lkotlin/jvm/functions/Function1;"

private fun refuse(detail: String): Nothing = throw PatchException("Inbox swipe: $detail")

private fun MutableMethod.destination(at: Int): Int {
    val code = implementation!!.instructions.toList()
    val addresses = code.runningFold(0) { pc, ins -> pc + ins.codeUnits }
    return addresses.indexOf(addresses[at] + (code[at] as OffsetInstruction).codeOffset).also {
        if (it !in code.indices) refuse("bad branch in ${hookId()}")
    }
}

internal fun injectInboxSwipe(plan: InboxSwipeGraph.Plan, methods: List<MutableMethod>) {
    if (methods.map { it.hookId() } != InboxSwipeGraph.EXPECTED) refuse("unexpected graph")
    val (builder, mount, cleanup, intercept, touch) = methods
    val gate = methods[5]
    val release = methods[6]
    val click = methods[7]
    val exits = mount.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }
    if (exits.size != 2 || exits.any { it in mount.jumpTargets() }) refuse("mount exits")
    val action = touch.implementation!!.instructions.indexOfFirst {
        (it as? ReferenceInstruction)?.reference?.toString() == "$EVENT->getAction()I"
    } + 2
    val stockFull = release.getInstruction(plan.full)
    val cancel = release.getInstruction(release.destination(plan.open - 1))
    val view = click.destination(plan.click)
    val invoke = click.destination(view + 2)
    val unit = click.destination(invoke + 1)

    // Only the builder's case 85. v19's original parameter has already moved to v4. Keep the snapshot
    // there except across 4a9's six-word range, where v6 (the spent config reader) is dead.
    builder.apply {
        addInstructions(plan.model, """
            if-eqz v19, :stock
            move-object/from16 v2, v19
            invoke-static {v2, v0}, $SWIPE_HOST->finish($OBJ$OBJ)$OBJ
            move-result-object v0
            check-cast v0, LX/2se;
            if-nez v0, :stock
            sget-object v0, LX/2se;->A02:LX/2se;
        """.trimIndent(), ExternalLabel("stock", getInstruction(plan.model)))
        addInstructions(plan.restore, "move-object/from16 v19, v6")
        addInstructions(plan.save, "move-object/from16 v6, v19")
        for ((at, override) in listOf(plan.mark to "v3, 0x1", plan.reply to "v4, 0x0", plan.master to "v2, 0x1")) {
            val decide = if (at == plan.master)
                "invoke-static {v0, v1}, $SWIPE_HOST->begin($OBJ$OBJ)$OBJ\nmove-result-object v19\n" else ""
            addInstructions(at, "${decide}if-eqz v19, :original\nconst/4 $override",
                ExternalLabel("original", getInstruction(at)))
        }
    }
    for (at in exits.reversed()) mount.addInstructions(at, "invoke-static {v6}, $SWIPE_HOST->bind($VIEW)V")
    mount.addInstructions(0, "invoke-static/range {p3 .. p3}, $SWIPE_HOST->unbind($OBJ)V")
    cleanup.addInstructions(0, "invoke-static {p3}, $SWIPE_HOST->unbind($OBJ)V")
    intercept.addInstructions(0, """
        invoke-static {p0, p1}, $SWIPE_HOST->intercept($VIEW$EVENT)Z
        move-result v0
        if-nez v0, :stock
        return v0
    """.trimIndent(), ExternalLabel("stock", intercept.getInstruction(0)))
    // A02 mounts the real tray. A managed MOVE can now translate A0F directly, skipping
    // A08's Litho width updates and the second, unflagged 06V haptic. Keep the common tail.
    val move = touch.implementation!!.instructions.indexOfFirst {
        (it as? ReferenceInstruction)?.reference?.toString() == "LX/7Yt;->A02()V"
    }
    val buzz = touch.implementation!!.instructions.indexOfFirst {
        (it as? ReferenceInstruction)?.reference?.toString() == "LX/06V;->A0A(${VIEW}I)V"
    }
    if (move <= action || buzz <= move || touch.getInstruction(buzz + 1).opcode != Opcode.CONST_4)
        refuse("unexpected MOVE tail")
    val up = touch.implementation!!.instructions.indexOfLast {
        (it as? ReferenceInstruction)?.reference?.toString() == "LX/7Yt;->A09(Z)V"
    }
    if (up <= buzz || touch.getInstruction(up + 1).opcode != Opcode.GOTO) refuse("unexpected UP tail")
    touch.addInstructions(up + 1, "invoke-static {p0}, $SWIPE_HOST->finishRelease($VIEW)V")
    touch.addInstructions(move + 1, """
        invoke-static {p0}, $SWIPE_HOST->drag($VIEW)Z
        move-result v0
        if-nez v0, :handled
    """.trimIndent(), ExternalLabel("handled", touch.getInstruction(buzz + 1)))
    // touch() consumes a full UP before A09. Both that result and invalid gestures
    // take the native animated CANCEL branch, keeping the host trace balanced.
    touch.addInstructions(action, """
        invoke-static {p0, p1, v2}, $SWIPE_HOST->touch($VIEW${EVENT}I)I
        move-result v2
    """.trimIndent())
    gate.addInstructions(0, """
        invoke-static {p0, p1, p2}, $SWIPE_HOST->gate(${VIEW}Ljava/lang/Integer;F)I
        move-result v0
        if-ltz v0, :stock
        if-eqz v0, :blocked
        const/4 v0, 0x1
        return v0
        :blocked
        const/4 v0, 0x0
        return v0
    """.trimIndent(), ExternalLabel("stock", gate.getInstruction(0)))
    // v5 is dead after the threshold check. Only an unmanaged row reaches the original FDh.
    // Guard the stock FDh call too: a managed short release cannot fire again.
    release.addInstructions(plan.full, """
        invoke-static {p0, v0, v1}, $SWIPE_HOST->dispatch(${VIEW}${OBJ}Ljava/lang/Integer;)I
        move-result v5
        if-ltz v5, :stock
        goto/16 :cancel
    """.trimIndent(), ExternalLabel("stock", stockFull), ExternalLabel("cancel", cancel))
    release.addInstructions(plan.open, """
        invoke-static {p0, v1}, $SWIPE_HOST->opening(${VIEW}Ljava/lang/Integer;)Z
        move-result v0
        if-eqz v0, :cancel
    """.trimIndent(), ExternalLabel("cancel", cancel))
    // A09(true) must jump to the same animated close as a short cancelled pull.
    val checkPull = plan.open - 5
    if (release.getInstruction(checkPull).opcode != Opcode.IF_EQZ ||
        release.getInstruction(checkPull - 1).opcode != Opcode.IF_NEZ ||
        release.destination(checkPull) != release.destination(checkPull - 1)) refuse("unexpected A09 pull guard")
    // Split case 94 before its jump to the shared view getter. Other cases never enter our guard.
    click.addInstructions(plan.click, """
        invoke-virtual {v5}, LX/1Y7;->A00()$VIEW
        move-result-object v2
        invoke-static {v0, v1, v2}, $SWIPE_HOST->permit($OBJ$OBJ$VIEW)Z
        move-result v3
        if-eqz v3, :unit
        goto/16 :invoke
    """.trimIndent(), ExternalLabel("unit", click.getInstruction(unit)), ExternalLabel("invoke", click.getInstruction(invoke)))
}

internal data class SwipeBridge(val id: String, val locals: Int, val body: String) {
    val result get() = id.substringAfter(')')
    private val name get() = id.substringAfter("->").substringBefore('(')
    fun build(stub: MutableMethod): MutableMethod {
        val code = stub.implementation?.instructions?.map { it.opcode }
        val expected = when (result) {
            "V" -> listOf(Opcode.RETURN_VOID)
            OBJ -> listOf(Opcode.CONST_4, Opcode.RETURN_OBJECT)
            else -> listOf(Opcode.CONST_4, Opcode.RETURN)
        }
        if (stub.hookId() != id || !AccessFlags.STATIC.isSet(stub.accessFlags) || code != expected) refuse("stub $name")
        return stub.emptyCopy(locals + stub.parameters.size).apply { addInstructions(0, body.trimIndent()) }
    }
}

internal val swipeBridges = buildList {
    fun field(id: String, owner: String, field: String) {
        add(SwipeBridge(id, 1, """
            check-cast p0, $owner
            iget-object v0, p0, $owner->$field
            return-object v0
        """))
    }
    field("$SWIPE_HOST->summary($OBJ)$OBJ", "LX/2TL;", "A02:$SUMMARY")
    field("$SWIPE_HOST->key($OBJ)$OBJ", SUMMARY, "A0f:$THREAD")
    field("$SWIPE_HOST->session($OBJ)$OBJ", "LX/2lM;", "A03:$SESSION")
    field("$SWIPE_HOST->marks($OBJ)$OBJ", "LX/2se;", "A00:$LIST")
    field("$SWIPE_HOST->options($OBJ)$OBJ", "LX/2se;", "A01:$LIST")
    field("$SWIPE_HOST->callback($OBJ)$OBJ", "LX/4a8;", "A06:$FN")
    field("$SWIPE_HOST->label($OBJ)$OBJ", "LX/4a8;", "A04:Ljava/lang/CharSequence;")
    field("$SWIPE_HOST->provider($OBJ)$OBJ", "LX/7Yt;", "A0G:LX/2si;")
    field("$SWIPE_HOST->handler($OBJ)$OBJ", "LX/7Yt;", "A0J:LX/8Bw;")
    field("$SWIPE_HOST->coordinator($OBJ)$OBJ", "LX/7Yt;", "A0I:LX/2lN;")
    field("$SWIPE_HOST->owner($OBJ)$OBJ", "LX/2lN;", "A00:LX/7Yt;")
    field("$SWIPE_HOST->fromProvider($OBJ)$OBJ", "LX/2si;", "A00:LX/2se;")
    // Other stock 8Bw implementations are outside the experimental graph.
    add(SwipeBridge("$SWIPE_HOST->fromHandler($OBJ)$OBJ", 1, """
        instance-of v0, p0, LX/2sk;
        if-eqz v0, :none
        check-cast p0, LX/2sk;
        iget-object v0, p0, LX/2sk;->A00:LX/2se;
        return-object v0
        :none
        const/4 v0, 0x0
        return-object v0
    """))
    field("$SWIPE_HOST->animator($OBJ)$OBJ", "LX/7Yt;", "A0B:Landroid/animation/ObjectAnimator;")
    field("$SWIPE_HOST->content($VIEW)$OBJ", "LX/7Yt;", "A0F:Lcom/facebook/litho/LithoView;")
    // Same mount table as ComponentHost.A0b(), without copying it into an ArrayList.
    add(SwipeBridge("$SWIPE_HOST->mounted(${VIEW}I)$OBJ", 2, """
        instance-of v0, p0, Lcom/facebook/litho/ComponentHost;
        if-eqz v0, :none
        check-cast p0, Lcom/facebook/litho/ComponentHost;
        iget-object v0, p0, Lcom/facebook/litho/ComponentHost;->A0O:LX/0Am;
        invoke-virtual {v0}, LX/0Am;->A00()I
        move-result v1
        if-ge p1, v1, :none
        invoke-virtual {v0, p1}, LX/0Am;->A05(I)$OBJ
        move-result-object v0
        if-eqz v0, :none
        check-cast v0, LX/2ch;
        iget-object v0, v0, LX/2ch;->A05:$OBJ
        return-object v0
        :none
        const/4 v0, 0x0
        return-object v0
    """))
    add(SwipeBridge("$SWIPE_HOST->unwrap($OBJ)$OBJ", 1, """
        instance-of v0, p0, LX/1WN;
        if-eqz v0, :plain
        check-cast p0, LX/1WN;
        iget-object v0, p0, LX/1WN;->A00:Landroid/graphics/drawable/Drawable;
        return-object v0
        :plain
        return-object p0
    """))
    add(SwipeBridge("$SWIPE_HOST->dragOrigin(${VIEW}Ljava/lang/Integer;)I", 1, """
        check-cast p0, LX/7Yt;
        iput-object p1, p0, LX/7Yt;->A0O:Ljava/lang/Integer;
        const/4 v0, 0x0
        iput-object v0, p0, LX/7Yt;->A0N:Ljava/lang/Integer;
        iput v0, p0, LX/7Yt;->A08:I
        iput v0, p0, LX/7Yt;->A0A:I
        iget v0, p0, LX/7Yt;->A06:I
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->make($LIST$LIST)$OBJ", 1, """
        new-instance v0, LX/2se;
        invoke-direct {v0, p0, p1}, LX/2se;-><init>($LIST$LIST)V
        return-object v0
    """))
    add(SwipeBridge("$SWIPE_HOST->homeSession($OBJ)$OBJ", 1, """
        check-cast p0, LX/1rh;
        invoke-static {p0}, LX/1rh;->A03(LX/1rh;)$SESSION
        move-result-object v0
        return-object v0
    """))
    add(SwipeBridge("$SWIPE_HOST->unread($OBJ)Z", 1, """
        check-cast p0, $SUMMARY
        invoke-static {p0}, LX/2XQ;->A0K($SUMMARY)Z
        move-result v0
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->archived($OBJ)Z", 2, """
        check-cast p0, $SUMMARY
        iget-object v0, p0, $SUMMARY->A11:LX/1Cr;
        sget-object v1, LX/1Cr;->A09:LX/1Cr;
        if-ne v0, v1, :no
        const/4 v0, 0x1
        return v0
        :no
        const/4 v0, 0x0
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->nativeFull(${OBJ}Ljava/lang/Integer;)Z", 1, """
        check-cast p0, LX/2sk;
        invoke-virtual {p0, p1}, LX/2sk;->FDh(Ljava/lang/Integer;)Z
        move-result v0
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->mirrorTray(${VIEW}Z)V", 0, """
        check-cast p0, LX/7Yt;
        iput-boolean p1, p0, LX/7Yt;->A0U:Z
        return-void
    """))
    add(SwipeBridge("$SWIPE_HOST->eligible($OBJ$OBJ)Z", 3, """
        check-cast p0, LX/2lM;
        check-cast p1, LX/2TL;
        iget-object v0, p1, LX/2TL;->A01:Lcom/facebook/common/util/TriState;
        invoke-virtual {v0}, Lcom/facebook/common/util/TriState;->isSet()Z
        move-result v0
        if-nez v0, :no
        iget-object v1, p1, LX/2TL;->A03:LX/24p;
        iget-object v0, p0, LX/2lM;->A0H:LX/24p;
        if-ne v0, v1, :no
        iget-object v2, p1, LX/2TL;->A02:$SUMMARY
        if-eqz v2, :no
        iget-object v0, v2, $SUMMARY->A11:LX/1Cr;
        sget-object p0, LX/24p;->A0A:LX/24p;
        if-ne v1, p0, :archived
        sget-object v1, LX/1Cr;->A0K:LX/1Cr;
        goto :folder
        :archived
        sget-object p0, LX/24p;->A03:LX/24p;
        if-ne v1, p0, :no
        sget-object v1, LX/1Cr;->A09:LX/1Cr;
        :folder
        if-ne v0, v1, :no
        iget-object v0, v2, $SUMMARY->A0f:$THREAD
        if-eqz v0, :no
        iget-object v0, v0, $THREAD->A07:LX/2Qh;
        sget-object v1, LX/2Qh;->A0P:LX/2Qh;
        if-eq v0, v1, :yes
        sget-object v1, LX/2Qh;->A0E:LX/2Qh;
        if-eq v0, v1, :yes
        sget-object v1, LX/2Qh;->A03:LX/2Qh;
        if-eq v0, v1, :yes
        sget-object v1, LX/2Qh;->A02:LX/2Qh;
        if-ne v0, v1, :no
        :yes
        const/4 v0, 0x1
        return v0
        :no
        const/4 v0, 0x0
        return v0
    """))
    // p0 action, p1 manager, p2 item. Reject even a valid enum if its callback has another owner.
    add(SwipeBridge("$SWIPE_HOST->role($OBJ$OBJ$OBJ)I", 4, """
        check-cast p0, LX/4a8;
        check-cast p2, LX/2TL;
        iget-object v0, p0, LX/4a8;->A02:LX/4a6;
        iget-object v1, p0, LX/4a8;->A06:$FN
        sget-object v2, LX/4a6;->A06:LX/4a6;
        if-ne v0, v2, :archive
        check-cast v1, LX/3Ii;
        iget v2, v1, LX/3Ii;->${'$'}t:I
        const/4 v3, 0x2
        if-ne v2, v3, :no
        iget-object v2, v1, LX/3Ii;->A00:$OBJ
        if-ne v2, p2, :no
        iget-object v2, v1, LX/3Ii;->A02:$OBJ
        if-ne v2, p1, :no
        const/4 v0, 0x1
        return v0
        :archive
        sget-object v2, LX/4a6;->A02:LX/4a6;
        if-ne v0, v2, :unarchive
        check-cast v1, LX/3IN;
        iget v2, v1, LX/3IN;->${'$'}t:I
        const/4 v3, 0x4
        if-ne v2, v3, :no
        iget-object v2, v1, LX/3IN;->A00:$OBJ
        if-ne v2, p2, :no
        iget-object v2, v1, LX/3IN;->A01:$OBJ
        if-ne v2, p1, :no
        const/4 v0, 0x2
        return v0
        :unarchive
        sget-object v2, LX/4a6;->A08:LX/4a6;
        if-ne v0, v2, :mark
        check-cast v1, LX/4Ar;
        iget v2, v1, LX/4Ar;->${'$'}t:I
        const/4 v3, 0x7
        if-ne v2, v3, :no
        iget-object v2, v1, LX/4Ar;->A00:$OBJ
        if-ne v2, p2, :no
        iget-object v2, v1, LX/4Ar;->A01:$OBJ
        if-ne v2, p1, :no
        const/4 v0, 0x5
        return v0
        :mark
        instance-of v2, v1, LX/4a9;
        if-eqz v2, :no
        check-cast v1, LX/4a9;
        iget-object v2, v1, LX/4a9;->${'$'}actionId:LX/4a6;
        if-ne v2, v0, :no
        iget-object v2, v1, LX/4a9;->${'$'}item:LX/2TL;
        if-ne v2, p2, :no
        iget-object v2, v1, LX/4a9;->this$0:LX/2lM;
        if-ne v2, p1, :no
        iget-object v2, v1, LX/4a9;->${'$'}threadSummary:$SUMMARY
        iget-object v3, p2, LX/2TL;->A02:$SUMMARY
        if-ne v2, v3, :no
        iget-boolean v2, v1, LX/4a9;->${'$'}isUnread:Z
        if-eqz v2, :unread
        sget-object v2, LX/4a6;->A04:LX/4a6;
        if-ne v2, v0, :no
        const/4 v0, 0x3
        return v0
        :unread
        sget-object v2, LX/4a6;->A05:LX/4a6;
        if-ne v2, v0, :no
        const/4 v0, 0x4
        return v0
        :no
        const/4 v0, 0x0
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->close($VIEW)V", 0, """
        check-cast p0, LX/7Yt;
        invoke-virtual {p0}, LX/7Yt;->A0D()V
        return-void
    """))
    // H3 saves A0N into A0M before clearing the binding. A0O and the shared
    // controller owner otherwise survive recycling. Never clear a sibling's owner.
    add(SwipeBridge("$SWIPE_HOST->resetTray($VIEW)I", 3, """
        check-cast p0, LX/7Yt;
        const/4 v0, 0x0
        iput-object v0, p0, LX/7Yt;->A0B:Landroid/animation/ObjectAnimator;
        iput-object v0, p0, LX/7Yt;->A0L:Ljava/lang/Integer;
        iput-object v0, p0, LX/7Yt;->A0M:Ljava/lang/Integer;
        iput-object v0, p0, LX/7Yt;->A0P:Ljava/lang/String;
        iput-boolean v0, p0, LX/7Yt;->A0T:Z
        iput v0, p0, LX/7Yt;->A08:I
        iput v0, p0, LX/7Yt;->A0A:I
        sget-object v1, LX/0PC;->A0C:Ljava/lang/Integer;
        iput-object v1, p0, LX/7Yt;->A0O:Ljava/lang/Integer;
        sget-object v1, LX/0PC;->A0Y:Ljava/lang/Integer;
        iput-object v1, p0, LX/7Yt;->A0N:Ljava/lang/Integer;
        iget-object v1, p0, LX/7Yt;->A0I:LX/2lN;
        if-eqz v1, :done
        iget-object v2, v1, LX/2lN;->A00:LX/7Yt;
        if-ne v2, p0, :done
        iput-object v0, v1, LX/2lN;->A00:LX/7Yt;
        :done
        iget v0, p0, LX/7Yt;->A06:I
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->trayWidth(${VIEW}I)I", 1, """
        check-cast p0, LX/7Yt;
        if-eqz p1, :mark
        iget v0, p0, LX/7Yt;->A09:I
        return v0
        :mark
        iget v0, p0, LX/7Yt;->A07:I
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->mirrored($VIEW)Z", 1, """
        check-cast p0, LX/7Yt;
        iget-boolean v0, p0, LX/7Yt;->A0U:Z
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->isList($VIEW)Z", 1, """
        instance-of v0, p0, $RV
        return v0
    """))
    add(SwipeBridge("$SWIPE_HOST->stable($VIEW$VIEW)Z", 1, """
        check-cast p0, $RV
        iget v0, p0, $RV->A06:I
        if-nez v0, :no
        invoke-virtual {p0}, $RV->A1T()Z
        move-result v0
        if-nez v0, :no
        invoke-virtual {p0}, $RV->A1U()Z
        move-result v0
        if-nez v0, :no
        invoke-static {p1}, $RV->A06($VIEW)I
        move-result v0
        if-ltz v0, :no
        const/4 v0, 0x1
        return v0
        :no
        const/4 v0, 0x0
        return v0
    """))
}

// Resolve every non-framework field/method used by the generated bridges before editing the host.
internal fun checkSwipeBridge(method: Method, lookup: (String) -> ClassDef?) {
    for (ins in method.implementation!!.instructions) {
        val ref = (ins as? ReferenceInstruction)?.reference?.toString() ?: continue
        val type = ref.substringBefore("->")
        val cls = lookup(type) ?: refuse("missing $type")
        if (!AccessFlags.PUBLIC.isSet(cls.accessFlags)) refuse("inaccessible $type")
        if ("->" !in ref) continue
        val flags = if ('(' in ref) cls.methods.singleOrNull { it.hookId() == ref }?.accessFlags
            else cls.fields.singleOrNull { it.toString() == ref }?.accessFlags
        val static = ins.opcode == Opcode.INVOKE_STATIC || ins.opcode == Opcode.SGET_OBJECT
        if (flags == null || !AccessFlags.PUBLIC.isSet(flags) || AccessFlags.STATIC.isSet(flags) != static)
            refuse("incompatible bridge $ref")
    }
}
