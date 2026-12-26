package compat;

import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Experimental graph for one measured build. Never inherited through a shared ControlProfile. */
public final class InboxSwipeGraph {
    private InboxSwipeGraph() {}
    public static final String SHA = "2e31dfb595c0dae6e653c0a32147b4d3e16a82faf7c2d50ba170d05eb1d53929";
    private static final String BIND = "(LX/1Wa;LX/1Uw;Ljava/lang/Object;)V";
    private static final String TOUCH = "(Landroid/view/MotionEvent;)Z";
    private static final String MODEL = "LX/2se;-><init>(Ljava/util/List;Ljava/util/List;)V";
    private static final String PREDICATE = "LX/2XQ;->A0K(Lcom/facebook/messaging/model/threads/ThreadSummary;)Z";
    public static final String FULL = "LX/8Bw;->FDh(Ljava/lang/Integer;)Z";
    public static final String GATE = "LX/7Yt;->A0C(Ljava/lang/Integer;F)Z";
    public static final String CLICK = "Lkotlin/jvm/functions/Function1;->invoke(Ljava/lang/Object;)Ljava/lang/Object;";
    public static final List<String> EXPECTED = Collections.unmodifiableList(Arrays.asList(
        "LX/3Ck;->A06(LX/3Ck;I)Ljava/lang/Object;", "LX/7CN;->A0u"+BIND, "LX/7CN;->A0w"+BIND,
        "LX/7Yt;->onInterceptTouchEvent"+TOUCH, "LX/7Yt;->onTouchEvent"+TOUCH, GATE,
        "LX/7Yt;->A09(Z)V", "LX/Dpo;->invoke(Ljava/lang/Object;)Ljava/lang/Object;"));
    private static final String[] SHAPES = {
        "5a9bdffeb9c4fb3146b46df1ba3c13af98a658858210a5b01e69037b93742768",
        "ce54239204027700cb6d3d1fb63bf83f20bd8513b448467904b6c8e2179cf3a8",
        "03b085c212cf85be41ca6c6b5f86ab6ebd5cdc4ce56bc55d2ba65cef2a6dcb8f",
        "efa8284802384df120c41a812500614032e9c224aba40d03ef0077eebb56e439",
        "bd5e67378f00a1a3d35b8d4b7372a6c398867815b044aed93cce346bcc704e51",
        "c9434598e840b2a22c4746a18a9dd7ddeed4b93c256f028edec2bcdd254b52ca",
        "1464cbe813d0b039c32f0fef5a41b257c1f5e550c85c6f33b1f6962509248969",
        "2e152314cad43c0d6ec8b88267c169975225f870339b606a89d9783d7ed2bf9b",
    };

    static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalArgumentException("inbox_swipe_ios: " + reason);
    }
    static String ref(Instruction i) {
        return i instanceof ReferenceInstruction ? ((ReferenceInstruction)i).getReference().toString() : "";
    }
    // An additional exact-build guard. Include operands and CFG, not DEX indices, debug records or file offsets.
    static String shape(Method m) {
        var impl = m.getImplementation();
        var s = new StringBuilder().append(m.getAccessFlags()).append('/').append(impl.getRegisterCount());
        for (var i : impl.getInstructions()) {
            s.append('|').append(i.getOpcode().name).append(':').append(ref(i));
            if (i instanceof OneRegisterInstruction) s.append('a').append(((OneRegisterInstruction)i).getRegisterA());
            if (i instanceof TwoRegisterInstruction) s.append('b').append(((TwoRegisterInstruction)i).getRegisterB());
            if (i instanceof ThreeRegisterInstruction) s.append('c').append(((ThreeRegisterInstruction)i).getRegisterC());
            if (i instanceof FiveRegisterInstruction) {
                var r = (FiveRegisterInstruction)i;
                int[] regs = {r.getRegisterC(),r.getRegisterD(),r.getRegisterE(),r.getRegisterF(),r.getRegisterG()};
                s.append(Arrays.toString(Arrays.copyOf(regs,r.getRegisterCount())));
            }
            if (i instanceof RegisterRangeInstruction) {
                var r = (RegisterRangeInstruction)i;
                s.append('r').append(r.getStartRegister()).append('+').append(r.getRegisterCount());
            }
            if (i instanceof WideLiteralInstruction) s.append('#').append(((WideLiteralInstruction)i).getWideLiteral());
            if (i instanceof OffsetInstruction) s.append('@').append(((OffsetInstruction)i).getCodeOffset());
            if (i instanceof SwitchPayload) for (var e : ((SwitchPayload)i).getSwitchElements())
                s.append('/').append(e.getKey()).append('=').append(e.getOffset());
        }
        for (var t : impl.getTryBlocks()) {
            s.append("try").append(t.getStartCodeAddress()).append('+').append(t.getCodeUnitCount());
            for (var e : t.getExceptionHandlers()) s.append(e.getExceptionType()).append('@').append(e.getHandlerCodeAddress());
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(s.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(Integer.toHexString((b & 255) + 256).substring(1));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static final class Body {
        final Method method;
        final List<Instruction> ins = new ArrayList<>();
        final List<String> refs = new ArrayList<>();
        final List<Integer> pc = new ArrayList<>();
        Body(Method method) {
            this.method = method;
            int p = 0;
            for (var i : method.getImplementation().getInstructions()) {
                pc.add(p); ins.add(i); refs.add(ref(i)); p += i.getCodeUnits();
            }
        }
        int unique(String symbol) {
            int i = refs.indexOf(symbol);
            require(i >= 0 && i == refs.lastIndexOf(symbol), method + " expected one " + symbol);
            return i;
        }
        int target(int i) {
            return pc.indexOf(pc.get(i) + ((OffsetInstruction)ins.get(i)).getCodeOffset());
        }
        int branch(int key) {
            for (int n=0; n<ins.size(); n++) if (ins.get(n).getOpcode()==Opcode.PACKED_SWITCH) {
                for (var e: ((SwitchPayload)ins.get(target(n))).getSwitchElements())
                    if (e.getKey()==key) return pc.indexOf(pc.get(n)+e.getOffset());
            }
            throw new IllegalArgumentException("Missing lambda case " + key);
        }
        int flag(int from, int to, long flag, int answer) {
            int match = -1;
            for (int i=from; i<to; i++) if (ins.get(i) instanceof WideLiteralInstruction &&
                    ((WideLiteralInstruction)ins.get(i)).getWideLiteral()==flag) {
                require(match<0 && refs.get(i+2).endsWith("MobileConfigUnsafeContext;->BJN(J)Z")
                    && ins.get(i+3).getOpcode()==Opcode.MOVE_RESULT && ins.get(i+4).getOpcode()==Opcode.IF_EQZ
                    && ((OneRegisterInstruction)ins.get(i+3)).getRegisterA()==answer, "flag data flow");
                match=i+4;
            }
            require(match>=0, "missing flag " + Long.toHexString(flag));
            return match;
        }
        boolean mentions(String symbol) {
            if (symbol.startsWith("(")) return method.toString().endsWith(symbol);
            if (symbol.startsWith("method:")) return method.toString().equals(symbol.substring(7));
            for (var s:refs) if (s.contains(symbol)) return true;
            return false;
        }
    }
    static Body one(Map<String,ClassDef> classes, String owner, String... evidence) {
        ClassDef cls = classes.get(owner);
        require(cls != null, "missing " + owner);
        Body result = null;
        outer: for (var method:cls.getMethods()) {
            if (method.getImplementation()==null) continue;
            Body body = new Body(method);
            for (String ref:evidence) if (!body.mentions(ref)) continue outer;
            require(result==null, "ambiguous " + owner + " " + Arrays.toString(evidence));
            result=body;
        }
        require(result!=null, "missing edge " + owner + " " + Arrays.toString(evidence));
        return result;
    }

    public static final class Plan {
        public final List<Method> hooks = new ArrayList<>();
        public final int master, reply, mark, save, restore, model, click, open, full;
        Plan(Body... h) {
            for (int i=0;i<h.length;i++) {
                Method m = h[i].method;
                require(m.toString().equals(EXPECTED.get(i)), "H"+(i+1)+" descriptor "+m);
                require(shape(m).equals(SHAPES[i]), "H"+(i+1)+" registers, instructions or control flow changed");
                hooks.add(m);
            }
            var b=h[0];
            int entry=b.branch(85);
            int make=b.unique(MODEL);
            require(entry>=0 && b.refs.get(entry+1).equals("LX/2lT;") && b.refs.get(entry+2).equals("LX/2lT;->A07:LX/2lM;")
                && b.refs.get(entry+4).equals("LX/2lT;->A08:LX/2TL;"), "H1 row input");
            master=b.flag(entry,make,0x810a88000046daL,2);
            reply=b.flag(master,make,0x810a88000146dbL,4);
            mark=b.flag(reply,make,0x810a88000246dcL,3);
            require(b.refs.get(b.target(master)).equals("LX/2se;->A02:LX/2se;")
                && b.target(b.target(mark)+1)==make-1 && b.refs.get(mark+1).equals(PREDICATE)
                && b.refs.get(b.target(reply)).contains("A0E(Ljava/util/List;)"),"H1 empty/merge edges");
            int range=b.unique("LX/4a9;-><init>(Lcom/facebook/messaging/model/threads/ThreadSummary;LX/4a6;LX/2lM;LX/2TL;Z)V");
            save=range-1; restore=range+1; model=make+1;
            require(((RegisterRangeInstruction)b.ins.get(range)).getStartRegister()==15 &&
                ((RegisterRangeInstruction)b.ins.get(range)).getRegisterCount()==6 &&
                ((TwoRegisterInstruction)b.ins.get(save)).getRegisterA()==19, "H1 /range liveness");
            full=h[6].unique(FULL);
            open=h[6].unique(GATE);
            require(h[6].target(open+2)==h[6].target(full-1) && h[6].target(full-1)>full,"H7 snap");
            int case94=h[7].branch(94);
            click=case94+6;
            int getView=h[7].target(click);
            require(h[7].refs.get(case94+3).equals("LX/TQL;") && h[7].refs.get(case94+4).equals("LX/TQL;->A01:LX/4a8;")
                && h[7].refs.get(getView).equals("LX/1Y7;->A00()Landroid/view/View;")
                && h[7].refs.get(h[7].target(getView+2)).equals(CLICK), "H8 click route");
        }
    }
    public static Plan find(Iterable<? extends ClassDef> classes) {
        Map<String,ClassDef> byType = new HashMap<>();
        for (var cls : classes) require(byType.put(cls.getType(),cls)==null, "duplicate class " + cls.getType());
        one(byType,"LX/3AK;","ThreadItemComponentPlugin","LX/2lT;-><init>","LX/2TL;");
        one(byType,"LX/3IN;","swipeinbox:archive");
        one(byType,"LX/3Ii;","swipeinbox:more");
        one(byType,"LX/4a9;","swipeinbox:markread","swipeinbox:markunread","LX/8TG;->A03");
        // These non-hook methods determine what a release does. Pin the enum assignments,
        // the callback case and lastOrNull itself as well as the caller's control flow.
        require(shape(one(byType,"LX/4a6;","ARCHIVE","UNARCHIVE","MORE","MARK_READ","MARK_UNREAD").method)
            .equals("fe65e36c8e27c95fff0e3389a0e9d54fd7667b51a1afefa381411b6b3f52d2df"),"action enum");
        require(shape(one(byType,"LX/24p;","ARCHIVED_FOLDER","INBOX").method)
            .equals("03a9ed6d467d020dc0612dd9eed355d5ea12bcd6d74d0a92545c45d755839c8e"),"folder");
        require(shape(one(byType,"LX/1Cr;","ARCHIVED","INBOX").method)
            .equals("5d3a7f2156c148d6031a96b0263b640e49c4109f89769078343260b58d6b5737"),"summary folder");
        require(shape(one(byType,"LX/4Ar;","swipeinbox:unarchive","LX/4a6;->A08:","LX/2lM;->A00(").method)
            .equals("2f4abef40fd67930c3f4c380d442a9f9e7c88196edbe90ce1b108e3c79ad7957"),"unarchive callback");
        one(byType,"LX/2lT;","LX/3Ck;-><init>","LX/2se;->A00","LX/2se;->A01","LX/2si;","LX/2lT;->A07(");
        one(byType,"LX/2lT;","LX/7CN;->A07:LX/2si;","LX/7CN;->A0A:LX/8Bw;");
        one(byType,"LX/2si;","LX/2si;->A00:LX/2se;","Ljava/lang/Object;-><init>");
        require(shape(one(byType,"LX/2sk;","LX/2sk;->A00:LX/2se;","LX/Vlv;->A0m(","LX/2se;->A00:","LX/2se;->A01:",CLICK).method)
            .equals("958333d7ae900219da6da7eb89d4ac43b6cb3589eef99244e4e7e4dbec9f1c69"),"FDh last action");
        require(shape(one(byType,"LX/Vlv;","method:LX/Vlv;->A0m(Ljava/util/List;)Ljava/lang/Object;").method)
            .equals("320f62e6a8d3e8a2bf88ca70c0be2165ec96854e9cf99dc0694c2402cec28527"),"lastOrNull");
        one(byType,"LX/7CN;","LX/7Yt;","getScaledTouchSlop");
        require("Landroid/widget/FrameLayout;".equals(byType.get("LX/7Yt;").getSuperclass()),"wrapper superclass");
        one(byType,"LX/TQM;","LX/TQL;->A01:LX/4a8;","Ljava/util/List;");
        one(byType,"LX/TQL;","LX/Dpo;->A00(","LX/4a8;->A03:");
        Body h1=one(byType,"LX/3Ck;",MODEL,"LX/2TL;->A02:",PREDICATE,"LX/3IN;-><init>","LX/3Ii;-><init>",
            "LX/2si;-><init>","LX/2sk;-><init>","Lcom/facebook/common/util/TriState;->isSet");
        Body h2=one(byType,"LX/7CN;","LX/7Yt;->A0G:","LX/7Yt;->A0J:","Ljava/util/Set;->add(");
        Body h3=one(byType,"LX/7CN;","LX/7Yt;->A0G:","LX/7Yt;->A0J:","Ljava/util/Set;->remove(");
        Body h4=one(byType,"LX/7Yt;","getRawX()","LX/7Yt;->A01:F","LX/7Yt;->A0B(F)");
        Body h5=one(byType,"LX/7Yt;","getRawX()",GATE,"LX/7Yt;->A09(Z)V");
        Body h6=one(byType,"LX/7Yt;","(Ljava/lang/Integer;F)Z","LX/5NA;->A1Q(I)Z","Math;->max(FF)F","LX/7Yt;->A07:I","LX/7Yt;->A09:I");
        Body h7=one(byType,"LX/7Yt;",GATE,FULL,"LX/7Yt;->A0J:");
        Body h8=one(byType,"LX/Dpo;","LX/TQL;->A01:","LX/4a8;->A06:",CLICK);
        return new Plan(h1,h2,h3,h4,h5,h6,h7,h8);
    }
}
