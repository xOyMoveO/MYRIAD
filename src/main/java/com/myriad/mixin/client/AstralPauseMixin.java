package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.duel.DuelClient;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.astral.*;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.lobby.HeroStage;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.hud.SkillTooltipDescriptions;
import com.myriad.client.overlay.KeyHintOverlay;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.GameManager;
import com.myriad.network.NetworkSetup.PlayerDataPayload;
import com.myriad.network.payload.MatchTabPayload;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import static com.myriad.client.gui.astral.Astral.*;

@Mixin(PauseScreen.class)
abstract class AstralPauseMixin extends Screen {
    @Shadow public abstract boolean showsPauseMenu();
    @Unique private boolean myriad$themed;
    @Unique private final HeroStage myriad$model=new HeroStage();
    @Unique private long myriad$openedAt;
    protected AstralPauseMixin(Component name) { super(name); }

    @Inject(method="init",at=@At("TAIL"))
    private void myriad$menu(CallbackInfo ci) {
        myriad$openedAt=com.myriad.client.gui.lobby.MenuMotion.nowMs();
        myriad$themed=showsPauseMenu() && enabled() && Option.UI_PAUSE.on() && height>=215 && width>=310;
        var duel=DuelClient.view();
        boolean duelMenu=showsPauseMenu() && DuelClient.active() && (duel.canSurrender() || duel.spectating());
        var nodes=List.copyOf(children());
        int count=duelMenu?3:2;
        for(var child:nodes) if (child instanceof Button && !(child instanceof SpriteIconButton)
                && !(child instanceof FriendsButton)) count++;
        int stride=(height*73/100)/count;
        if(stride<13) myriad$themed=false;
        if(!myriad$themed) {
            if(duelMenu) addRenderableWidget(new AstralButton(width-99,5,94,18,
                    DuelClient.text(duel.spectating()?"camera":"surrender"),false,()->DuelClient.pause(this)));
            return;
        }
        int x=width/16,y=height/5,w=Math.min(width/3,Math.max(108,stride*5)),h=stride-2,icons=0;
        if(duelMenu) {
            addRenderableWidget(new AstralButton(x,y,w,h,
                    DuelClient.text(duel.spectating()?"camera":"surrender"),false,()->DuelClient.pause(this)));
            y+=stride;
        }
        for(var child:nodes) {
            if(child instanceof StringWidget title) { removeWidget(title); continue; }
            if(!(child instanceof Button b)) continue;
            if(b instanceof SpriteIconButton || b instanceof FriendsButton) {
                b.setPosition(width/2-12,8+24*icons++);
                // The native reporting icon already explains when there is nobody to report.
                AstralButton.style(b);
                continue;
            }
            Component name=b.getMessage();
            if (minecraft.isLocalServer() && name.getString().equals(net.minecraft.network.chat.CommonComponents
                    .disconnectButtonLabel(true).getString())) name = text("local_quit");
            boolean settings=name.getString().equals(Component.translatable("menu.options").getString());
            removeWidget(b);
            var proxy=addRenderableWidget(new AstralButton(x,y,w,h,name,false,()->{
                if(settings) minecraft.gui.setScreen(new ThemeScreen(this));
                else if(b.active) b.onPress(new KeyEvent(13,13,0));
            }));
            proxy.active=b.active;
            if(!b.active) proxy.setTooltip(Tooltip.create(name.copy().append(" · ").append(text("unavailable"))));
            y+=stride;
            if (settings) {
                addRenderableWidget(new AstralButton(x,y,w,h,text("myriad"),false,
                        ()->minecraft.gui.setScreen(new ClientOptionsScreen(this))));
                addRenderableWidget(new AstralButton(x,y+stride,w,h,text("archive"),false,
                        ()->minecraft.gui.setScreen(new HeroArchiveScreen(this))));
                y+=stride*2;
            }
        }
    }
    @Inject(method="extractRenderState",at=@At("HEAD"),cancellable=true)
    private void myriad$render(GuiGraphicsExtractor g,int mx,int my,float dt,CallbackInfo ci) {
        if(!myriad$themed) return;
        ci.cancel();
        int x=width/16;
        int logo=height/10;
        image(g,"sigil",x,height/30,logo,logo);
        label(g,heading(Component.literal("万象")),x+logo*2,height/12,logo*2,logo*.073f,GOLD);
        boolean paused=minecraft.hasSingleplayerServer() && !minecraft.getSingleplayerServer().isPublished();
        var status=text(paused?"paused":"running").copy();
        float openP=com.myriad.client.gui.lobby.MenuMotion.openProgress(myriad$openedAt);
        int slideX=Math.round((1f-openP)*14f);
        int w=Math.min(width*41/100,height*4/5),h=height*8/10,l=width-x-w+slideX,t=height/10;
        panel(g,l,t,w,h);
        int mid=l+w/2;
        var p=ClientDataHolder.currentPlayerSnapshot(minecraft);
        var phase=ClientDataHolder.phase();
        boolean match=p!=null && !p.training() && (phase==GameManager.Phase.PLAYING || phase==GameManager.Phase.ENDED);
        CharacterType hero=p==null || !p.modEnabled() || !(match || p.training() || p.combatPreparing())
                ? null : CharacterType.byId(p.characterId());
        if(hero!=null) {
            long elapsed=match?MatchTabOverlay.elapsedTicks():-1;
            var roster=elapsed>=0?MatchTabOverlay.players():List.<MatchTabPayload.Entry>of();
            MatchTabPayload.Entry self=null;
            int blue=0,red=0;
            boolean ai=false;
            for(var entry:roster) {
                if(entry.faction()==1) blue++;
                if(entry.faction()==2) red++;
                ai|=entry.ai();
                if(entry.id().equals(minecraft.player.getUUID()) && entry.character().equals(p.characterId())
                        && entry.faction()==p.factionId()) self=entry;
            }
            if(match && !DuelClient.active()) status.append("    ").append(p.remainTicks()>=0
                    ? text("pause.remaining",MatchTabOverlay.formatTime((long)p.remainTicks()+19))
                    : Component.literal(self==null?"—":MatchTabOverlay.formatTime(elapsed)));
            var arena=(DuelClient.active()?DuelClient.text("title"):myriad$arena(p)).copy();
            if(!DuelClient.active() && self!=null && blue>0 && red>0) arena.append("   "+blue+"v"+red+(ai?"   AI":""));
            var score=match?text("level_score",p.level(),p.guardianScore(),p.destructionScore())
                    :Component.translatable("hud.myriad.combat.level",p.level());
            // Tab gold counts all income this match. Use the same spendable balance as the HUD.
            if(DuelClient.active()) {
                var duel = DuelClient.view();
                score=DuelClient.text("round",duel.round()).copy().append("   "+duel.self().score()+" : "+duel.rival().score());
            }
            var stats=Component.translatable("hud.myriad.combat.gold",p.gold());
            if(match && !DuelClient.active()) {
                String kda=self==null?"—":self.kills()+"/"+self.deaths()+"/"+self.assists();
                stats=Component.literal("K/D/A  "+kda+"    ").append(stats);
            }
            int respawn=p.buffs().getOrDefault("hero_respawn",0);
            var health=respawn>0?Component.translatable("tab.myriad.respawn",Math.ceilDiv(respawn,20))
                    :Component.translatable("hud.myriad.combat.health",(int)Math.ceil(p.health()),(int)Math.ceil(p.maxHealth()));
            myriad$model.drawWinner(g,hero,null,l+6,t+6,w-12,h*39/100);
            float scale=h*.0048f;
            label(g,heading(Component.translatable(hero.nameKey())),mid,t+h*46/100,w-14,h*.0065f,GOLD);
            label(g,body(arena),mid,t+h*54/100,w-16,scale,JADE);
            label(g,body(score),mid,t+h*61/100,w-16,scale,WHITE);
            label(g,body(stats),mid,t+h*68/100,w-16,scale,GOLD);
            label(g,body(health),mid,t+h*75/100,w-16,scale,respawn>0?RED:WHITE);
            myriad$skills(g,mx,my,hero,p,mid,t+h*81/100,Math.min((w-24)/5,h/7));
            var keys=text("pause.info",KeyHintOverlay.keyName(MyriadClient.KEY_INFO)).copy();
            if(match && !minecraft.gui.hud.isHidden() && HudLayoutConfig.state(HudLayoutConfig.Element.TAB).visible())
                keys.append("    ").append(text("pause.tab",KeyHintOverlay.keyName(minecraft.options.keyPlayerList)));
            var hints=body(keys);
            int room=Math.min(width/2-x,Math.round(font.width(hints)*scale));
            int cy=height*96/100,pad=(int)Math.ceil(scale*6);
            g.fill(x-3,cy-pad,x+room+3,cy+pad,0xc0080f20);
            label(g,hints,x+room/2,cy,room,scale,WHITE);
        } else {
            int s=Math.min(w-12,h/2);
            image(g,"sigil",mid-s/2,t+h/3-s/2,s,s);
            var server=minecraft.getCurrentServer();
            String world=minecraft.hasSingleplayerServer()?minecraft.getSingleplayerServer().getWorldData().getLevelName()
                    :server==null?"":server.name;
            label(g,heading(Component.literal(world)),mid,t+h*2/3,w-18,h*.007f,GOLD);
            if (minecraft.level != null) {
                var dimension = minecraft.level.dimension().identifier();
                String key = switch (dimension.toString()) {
                    case "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end" -> dimension.getPath();
                    case "myriad:lobby" -> "lobby_dimension";
                    case "myriad:training_ground" -> "training_dimension";
                    case "myriad:arena_3v3" -> "arena_dimension";
                    default -> "";
                };
                int baseline = t + h * 4 / 5;
                label(g,body(key.isEmpty() ? Component.literal(dimension.getPath()) : text(key)),mid,baseline,w-16,h*.005f,MUTED);
                if (Math.abs(mx-mid) < w/2 && Math.abs(my-baseline) < 10)
                    g.setTooltipForNextFrame(font, Component.literal(dimension.toString()).withColor(MUTED), mx, my);
            }
        }
        var line=body(status);
        int room=width/2-x-14;
        if(font.width(line)<=room) g.text(font,line,x,height*15/100,paused?JADE:GOLD);
        else label(g,line,x+room/2,height*15/100+4,room,1,paused?JADE:GOLD);
        super.extractRenderState(g,mx,my,dt);
    }

    @Unique
    private static Component myriad$arena(PlayerDataPayload p) {
        if(p.training()) return text("pause.training");
        var snap=LobbyClient.snapshot();
        if(snap==null || !snap.participant()) return Component.literal("—");
        Component name=switch(snap.arena()) {
            case "3v3" -> snap.cloudforge() ? Component.translatable("archive.myriad.cloudforge") : text("pause.lane");
            case "5v5" -> Component.translatable("screen.myriad.report.arena.5v5");
            default -> Component.literal("—");
        };
        if(!p.combatPreparing()) return name;
        return name.copy().append("   ").append(snap.preparationSeconds()>=0
                ? Component.translatable("hud.myriad.match.preparation",snap.preparationSeconds())
                : Component.translatable("tab.myriad.waiting"));
    }

    @Unique
    private void myriad$skills(GuiGraphicsExtractor g,int mx,int my,CharacterType hero,PlayerDataPayload p,
                               int mid,int y,int size) {
        for(int i=0;i<5;i++) {
            var skill=i==0?FirstGroupSkills.selected(hero.getId(),0,p.skillLevels()):FirstGroupSkills.resolve(hero,i-1,p.skillLevels());
            int x=mid-(size+2)*5/2+i*(size+2)+1;
            int rank=skill==null?0:p.skillLevels().getOrDefault(skill.getId(),0);
            boolean equipped=rank>0 || skill instanceof AbilitySkill a && a.baseAvailable();
            if(equipped) SkillIcon.drawArtwork(g,font,x,y,size,skill);
            else g.outline(x,y,size,size,0x886797ae);
            if(mx<x || mx>=x+size || my<y || my>=y+size) continue;
            g.outline(x,y,size,size,JADE);
            var tip=Component.empty().append(i==0?Component.translatable("hud.myriad.combat.passive")
                    :KeyHintOverlay.keyName(KeyHintOverlay.skills().get(i-1).binding()));
            if(equipped && skill instanceof AbilitySkill ability) {
                tip.append("   "+SkillTooltipDescriptions.abilityName(ability)).append("\n").append(rank>0
                        ? Component.translatable("archive.myriad.equipped",rank)
                        : Component.translatable("screen.myriad.rivet.anchor_rank",rank,ability.maxRank()));
            } else tip.append("   ").append(text("pause.unlearned"));
            g.setTooltipForNextFrame(font.split(tip,Math.min(width-24,230)),mx,my);
        }
    }
}
