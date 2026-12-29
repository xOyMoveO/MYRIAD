package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.lobby.AiLobbyConfig;
import com.myriad.game.lobby.AiLobbyConfig.TeamSplitMode;
import com.myriad.network.payload.AiLobbySnapshotPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Invitations show a locked server roster. A personal draft is never overwritten by a visitor's invitation. */
public final class AiLobbyScreen extends PanelScreen {
    private final Screen parent;
    private final long expected;
    private final Object session;
    private AiLobbyConfig draft = AiLobbyConfig.defaults();
    // A seat, side or global edit is tentative until Done. The lineup owns the committed draft.
    private AiLobbyConfig working;
    private Boolean editAlerts;
    private TeamSplitMode split = TeamSplitMode.MANUAL_SIDES;
    private AiLobbySnapshotPayload view;
    private boolean initialized, custom, confirmLeave, compact;
    private int x, span, col, top, row, bottom, edit = -1;
    private long waiting;
    private PolishButton submit;

    public AiLobbyScreen(Screen parent) { this(parent,0); }
    public AiLobbyScreen(Screen parent,long expected) {
        super(ai("title"),PanelAudio.Scene.AI);
        this.parent=parent;
        this.expected=expected;
        session=minecraft.getConnection();
        LobbyClient.sendAiAction("refresh",0,"","");
    }

    static Component ai(String key,Object... args) { return Component.translatable("lobby.myriad.ai."+key,args); }
    @Override public void onClose() {
        if (working != null) finishEdit(false);
        else minecraft.gui.setScreen(parent);
    }

    private void beginEdit(int target) {
        if (working != null || !custom || active() || waiting != 0) return;
        working = draft.copy();
        edit = target;
        rebuildWidgets();
    }

    private void discardEdit() {
        working = null;
        editAlerts = null;
        edit = -1;
    }

    private void finishEdit(boolean save) {
        if (working == null || minecraft.gui.screen() != this || session != minecraft.getConnection()) return;
        var current = LobbyClient.aiSnapshot();
        String origin = edit == 0 ? "global" : edit >= 6 ? "team" + (edit - 6) : "seat" + edit;
        if (save && current != null && !current.inviteActive() && current.soloMode() == solo()
                && current.inviteToken() == view.inviteToken() && working.validate(solo()).valid()) {
            draft = working;
            if (editAlerts != null) Option.AI_INVITES.set(editAlerts ? 1 : 0);
        }
        discardEdit();
        rebuildWidgets();
        focusAction(origin);
    }

    public void update() {
        var next=LobbyClient.aiSnapshot();
        if (expected != 0 && (next == null || next.inviteToken() != expected)) { onClose(); return; }
        if (view == next) return;
        if (next == null || view == null || view.inviteToken() != next.inviteToken()
                || view.soloMode() != next.soloMode() || next.inviteActive() && working != null) {
            confirmLeave=false;
            discardEdit();
        }
        if (next != null && (next.inviteActive() || !next.lastFeedback().isBlank())) waiting=0;
        rebuildWidgets();
    }

    @Override public void tick() {
        if (session != minecraft.getConnection() || LobbyClient.drafting()) {
            if (minecraft.gui.screen()==this) minecraft.gui.setScreen(null);
            return;
        }
        if (expected!=0 && (view==null || expected!=view.inviteToken())) { onClose(); return; }
        if (waiting!=0 && MenuMotion.nowMs()-waiting>3500) {
            waiting=0;
            LobbyClient.sendAiAction("refresh",0,"","");
            rebuildWidgets();
        }
        if (submit!=null && view!=null && view.canJoinInvite()) submit.active=!AiInvitation.pending();
    }

    private boolean solo() { return view!=null && view.soloMode(); }
    private boolean active() { return view!=null && view.inviteActive(); }
    private AiLobbyConfig config() {
        return custom ? draft : AiLobbyConfig.defaults().setGlobalDifficulty(draft.globalDifficulty());
    }

    AiPlans.Plan plan(String name) { return new AiPlans.Plan(name,split.id,config().toJsonString()); }
    boolean load(AiPlans.Plan plan) {
        var next=plan.validated(solo());
        var current=LobbyClient.aiSnapshot();
        if (next==null || current==null || current.inviteActive() || current.soloMode()!=solo()
                || session!=minecraft.getConnection()) return false;
        draft=next;
        split=TeamSplitMode.byId(plan.split());
        custom=true;
        return true;
    }

    private PolishButton button(String key, int bx,int by,int w,Component label,Kind kind,Runnable action) {
        return place(key,ui.button(bx,by,w,20,label,kind,action));
    }
    private void change(Runnable action) { action.run(); rebuildWidgets(); }

    @Override protected void buildPanel() {
        view=LobbyClient.aiSnapshot();
        submit=null;
        if (view!=null && !active() && !initialized && !view.configJson().isBlank()) {
            var initial=AiLobbyConfig.parseStrict(view.configJson());
            if (initial!=null && initial.validate(solo()).valid()) {
                draft=initial;
                split=TeamSplitMode.byId(view.splitMode());
                custom=!draft.equals(AiLobbyConfig.defaults());
            }
            initialized=true;
        }
        span=Math.min(width-20,Math.min(840,Math.round(height*1.95f)));
        x=(width-span)/2;
        compact=span<462 || height<286;
        col=(span-(compact?6:16))/(compact?2:3);
        top=Math.max(39,(height-306)/2+36);
        bottom=Math.min(height-27,top+241);
        row=Math.clamp((bottom-top-(compact?83:50))/3,30,61);
        if (working != null && !active()) { editor(); return; }
        button("back",x,bottom,Math.min(76,span/5),Component.translatable("gui.back"),Kind.SECONDARY,this::onClose);
        if(view==null || expected!=0 && expected!=view.inviteToken()) return;
        if(!active()) {
            button("quick",x+span-158,top-29,74,ai("quick"),Kind.TAB,()->change(()->custom=false)).selected(!custom);
            button("custom",x+span-80,top-29,80,ai("custom"),Kind.TAB,()->change(()->custom=true)).selected(custom);
            options();
        }
        if(custom && !active()) for(int i=0;i<2;i++) {
            int side=i;
            button("team"+i, x+i*(col+6)+4,top+1,col-8,ai(i==0?"team_alpha":"team_beta").copy().append("  ›"),
                    Kind.TAB,()->beginEdit(6+side));
        }
        var config=config();
        for(int i=0;i<6;i++) seat(i,config);
        actions();
    }

    private void seat(int slot,AiLobbyConfig cfg) {
        int side=slot/3;
        int sx=x+side*(col+6)+5, y=top+22+slot%3*row;
        boolean human=slot==0;
        Component name=Component.literal(minecraft.player==null?"":minecraft.player.getGameProfile().name());
        Component detail=ai("you");
        Identifier portrait=null;
        if(active()) {
            if (slot>=view.slots().size()) return;
            var entry=view.slots().get(slot);
            human=entry.human();
            if (human) {
                name=Component.literal(entry.playerName());
                detail=ai(entry.playerId().equals(view.hostId())?"host":"human");
            } else {
                name=ai("bot",ai("diff."+entry.effectiveDifficulty()));
                detail=stats(entry.damagePercent(),entry.durabilityPercent(),entry.economyPercent());
            }
        } else if (!human) {
            var hero=CharacterType.byId(cfg.slotPinnedRole(slot));
            var difficulty=ai("diff."+cfg.effectiveDifficulty(slot).id());
            if (hero!=null) {
                portrait=Identifier.parse("myriad:textures/gui/sprites/portraits/"+hero.getId()+".png");
                name=Component.translatable(hero.nameKey()).append(" · ").append(difficulty);
            } else name=ai("bot",difficulty);
            var assist=cfg.effectiveAssist(slot);
            detail=stats(assist.damagePercent(),assist.tankinessPercent(),assist.incomePercent());
        }
        final boolean editable=!active() && !human && custom;
        var card=place("seat"+slot,ui.card(sx,y,col-10,row-2,name,detail,portrait,
                ()->{if(editable) beginEdit(slot);}));
        card.active=editable;
    }

    private Component stats(int a,int b,int c) {
        return a==100 && b==100 && c==100 ? ai("base") : Component.literal(a+"% / "+b+"% / "+c+"%");
    }

    private void options() {
        int sx=compact?x:x+2*col+20, y=compact?top+3*row+27:top+26;
        int w=compact?(span-12)/3:span-2*col-26;
        var levels=java.util.Arrays.stream(AiDifficulty.values()).map(d->ai("difficulty_btn",ai("diff."+d.id()))).toList();
        place("difficulty",ui.dropdown(sx,y,w,20,levels,draft.globalDifficulty().ordinal(),
                i->change(()->draft.setGlobalDifficulty(AiDifficulty.values()[i]))));
        int second=compact?sx+w+6:sx, third=compact?second+w+6:sx;
        int gap=compact?0:25;
        if (!solo()) {
            place("split",ui.dropdown(second,y+gap,w,20,List.of(ai("manual"),ai("random")),split.ordinal(),
                    i->split=TeamSplitMode.values()[i]));
        } else {
            button("auto",second,y+gap,w,ai("reset_auto"),Kind.SECONDARY,()->change(draft::resetAllAuto));
        }
        button("plans",third,y+gap*2,w,ai("plans"),Kind.SECONDARY,()->minecraft.gui.setScreen(new AiPlanScreen(this)));
        if(!compact) {
            button("reset",sx,y+gap*3,w,ai("restore"),Kind.SECONDARY,this::reset);
            place("alerts",ui.toggle(sx,y+gap*4,w,20,AiInvitation.text("alerts"),Option.AI_INVITES.on(),
                    v->Option.AI_INVITES.set(v?1:0)));
            if (custom) button("global",sx,y+gap*5,w,ai("global"),Kind.SECONDARY,()->beginEdit(0));
        } else {
            button("reset",x+span/5+4,bottom,span/5,ai("restore"),Kind.SECONDARY,this::reset);
            if (custom) button("global",x+2*(span/5+4),bottom,span/6,ai("global"),Kind.SECONDARY,()->beginEdit(0));
        }
    }

    private void reset() {
        draft=AiLobbyConfig.defaults();
        split=TeamSplitMode.MANUAL_SIDES;
        rebuildWidgets();
    }

    private void actions() {
        int w=Math.min(164,span*37/100);
        int right=x+span-w;
        if(view.queueFullRedirect()) {
            submit=button("queue",right,bottom,w,ai("goto_pure_queue"),Kind.PRIMARY,()-> {
                onClose();
                if (!(parent instanceof LobbyScreen)) LobbyClient.openLobby();
            });
        } else if (!active()) {
            submit=button("start",right,bottom,w,ai(solo()?"solo_start":"invite_create"),Kind.PRIMARY,this::start);
            submit.active=view.aiAvailable() && config().validate(solo()).valid() && LobbyClient.party().members().isEmpty();
            if (waiting!=0) submit.state(PolishButton.State.WAITING,AiInvitation.text("pending"));
        } else if (!view.inInvite()) {
            long token=view.inviteToken();
            submit=button("join",right,bottom,w,ai("join_invite"),Kind.PRIMARY,
                    ()->AiInvitation.join(this,token,false));
            submit.active=view.canJoinInvite() && !AiInvitation.pending();
        } else {
            long token=view.inviteToken();
            if (!"random".equals(view.splitMode())) {
                var sw=button("switch",right-w+10,bottom,w-15,view.switchCooldownSeconds()>0
                        ?ai("switch_cd",view.switchCooldownSeconds()):ai("switch_side"),Kind.SECONDARY,
                        ()->LobbyClient.sendAiAction("invite_switch",token,"",""));
                sw.active=!view.switchLocked();
            }
            button("withdraw",right,bottom,w,ai(confirmLeave?"confirm_leave":view.isHost()?"cancel_invite":"withdraw_invite"),
                    Kind.DANGER,()->{
                        if (!confirmLeave) change(()->confirmLeave=true);
                        else LobbyClient.sendAiAction("invite_leave",token,"","");
                    });
        }
        primary("back");
    }

    private void start() {
        var target=view;
        var draftCopy=config().copy();
        String splitId=split.id;
        if(waiting!=0 || !draftCopy.validate(solo()).valid()) return;
        SkillKeyGuide.before(this,()->{
            var latest=LobbyClient.aiSnapshot();
            if (minecraft.gui.screen()!=this || minecraft.getConnection()!=session || latest==null
                    || latest.inviteActive() || !latest.aiAvailable() || latest.soloMode()!=target.soloMode()
                    || !LobbyClient.party().members().isEmpty()) return;
            waiting=MenuMotion.nowMs();
            submit.state(PolishButton.State.WAITING,AiInvitation.text("pending"));
            LobbyClient.sendAiAction(solo()?"solo_start":"invite_create",0,splitId,draftCopy.toJsonString());
        });
    }

    private void editor() {
        var pending = working;
        int w=Math.min(span-24,300), left=(width-w)/2, y=(height-214)/2+29;
        if(edit>0 && edit<6 && solo()) {
            var roles=new ArrayList<String>();
            roles.add("");
            outer: for(var hero:AiHeroPool.POOL) {
                for(int i=1;i<6;i++) if(i!=edit && hero.getId().equals(pending.slotPinnedRole(i))) continue outer;
                roles.add(hero.getId());
            }
            place("hero",ui.dropdown(left,y,w,20,roles.stream().map(id->id.isEmpty()?ai("auto_role"):
                    Component.translatable(CharacterType.byId(id).nameKey())).toList(),roles.indexOf(pending.slotPinnedRole(edit)),
                    i->pending.setSlotPinnedRole(edit,roles.get(i))));
        } else {
            place("alerts",ui.toggle(left,y,w,20,AiInvitation.text("alerts"),
                    editAlerts == null ? Option.AI_INVITES.on() : editAlerts, v -> editAlerts = v));
        }
        var difficulties=java.util.Arrays.stream(AiDifficulty.values()).map(d->ai("difficulty_btn",ai("diff."+d.id()))).toList();
        var difficulty=edit==0?pending.globalDifficulty():edit>=6?pending.effectiveTeamDifficulty(edit==6):pending.effectiveDifficulty(edit);
        place("level",ui.dropdown(left,y+25,w,20,difficulties,difficulty.ordinal(), i->{
            if(edit==0) pending.setGlobalDifficulty(AiDifficulty.values()[i]);
            else if(edit>=6) pending.setTeamDifficulty(edit==6,AiDifficulty.values()[i]);
            else pending.setSlotDifficulty(edit,AiDifficulty.values()[i]);
        }));
        var a=edit==0?pending.globalAssist():edit>=6?pending.effectiveTeamAssist(edit==6):pending.effectiveAssist(edit);
        int[] values={a.damagePercent(),a.tankinessPercent(),a.incomePercent()};
        String[] names={"assist_dmg","assist_dur","assist_eco"};
        for(int i=0;i<3;i++) {
            int axis=i;
            var choices=IntStream.rangeClosed(10,40).mapToObj(n->ai(names[axis],n*5)).toList();
            place(names[i],ui.dropdown(left,y+50+i*25,w,20,choices,values[i]/5-10,j->{
                values[axis]=50+j*5;
                var assist=new AiStatAssist(values[0],values[1],values[2]);
                if(edit==0) pending.setGlobalAssist(assist);
                else if(edit>=6) pending.setTeamAssist(edit==6,assist);
                else pending.setSlotAssist(edit,assist);
            }));
        }
        button("inherit",left,y+128,w,ai("restore"),Kind.SECONDARY,()->change(()->{
            if(edit==0) pending.setGlobalAssist(AiStatAssist.NONE).setGlobalDifficulty(AiDifficulty.DEFAULT);
            else if(edit>=6) pending.setTeamAssist(edit==6,null).setTeamDifficulty(edit==6,null);
            else { pending.clearSlotOverrides(edit); pending.setSlotPinnedRole(edit,""); }
        }));
        int half = (w - 6) / 2;
        button("cancel", left, y+154, half, Component.translatable("gui.cancel"), Kind.SECONDARY, this::onClose);
        button("done", left+half+6, y+154, w-half-6, Component.translatable("gui.done"), Kind.PRIMARY,
                () -> finishEdit(true)).active = pending.validate(solo()).valid();
        primary(edit > 0 && edit < 6 && solo() ? "hero" : "level");
    }

    private Component information() {
        if(view==null) return ai("syncing");
        if(view.queueFullRedirect()) return AiInvitation.text("full");
        if(confirmLeave) return ai("leave_warning");
        if(!view.aiUnavailableReason().isBlank() && !active()) return ai("reason."+view.aiUnavailableReason(),view.cancelCooldownSeconds());
        if(active()) {
            if(view.opposingHumansAlert()) return ai("opposing_alert");
            return ai("invite_header",view.hostName(),ai("split."+view.splitMode()),view.remainingSeconds());
        }
        return custom?ai("edit_help"):ai(solo()?"solo_rule_hint":"multi_rule_hint");
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        art.draw(g,width,height,PageArt.Theme.AI);
        if(edit>=0 && !active()) {
            int w=Math.min(span-24,300), left=(width-w)/2, y=(height-214)/2;
            panel(g,left-10,y,w+20,214);
            text(g,edit==0?ai("global"):edit>=6?ai(edit==6?"team_alpha":"team_beta"):ai("seat",edit/3==0?"A":"B",edit%3+1),left,y+10,w,GOLD);
        } else {
            int y=top-23;
            Astral.icon(g,"gem",x,y-3,16);
            text(g,title,x+22,y,span-(active()?100:186),GOLD);
            if(active()) text(g,ai("countdown_badge",view.remainingSeconds()),x+span-80,y,80,JADE);
            for(int i=0;i<2;i++) {
                int left=x+i*(col+6);
                panel(g,left,top,col,row*3+25);
                if(!custom || active()) text(g,ai(i==0?"team_alpha":"team_beta"),left+8,top+8,col-16,i==0?JADE:DANGER);
            }
            if(!compact) {
                int right=x+2*col+12, w=span-2*col-12;
                panel(g,right,top,w,Math.max(row*3+25,custom&&!active()?176:150));
                text(g,ai(active()?"invitation":"config"),right+8,top+8,w-16,GOLD);
                if(active()) {
                    long humans=view.slots().stream().filter(AiLobbySnapshotPayload.SlotView::human).count();
                    text(g,Component.literal(view.hostName()),right+8,top+30,w-16,TEXT);
                    text(g,AiInvitation.text("seats",humans,5,5-humans),right+8,top+47,w-16,JADE);
                    wrapped(g,ai("split."+view.splitMode()),right+8,top+66,w-16,28,MUTED);
                    wrapped(g,ai("faction_random_notice"),right+8,top+96,w-16,45,TEXT);
                }
            }
            int info=bottom-23;
            wrapped(g,information(),x,info,span,22,confirmLeave || view!=null&&!view.aiAvailable()?DANGER:MUTED);
        }
        super.extractRenderState(g,mx,my,dt);
    }
}
