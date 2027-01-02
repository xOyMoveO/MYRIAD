package com.myriad.mixin.client;

import com.myriad.client.gui.astral.*;
import com.myriad.client.gui.realm.RealmJournalScreen;
import com.myriad.client.intro.TrialClient;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.*;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import static com.myriad.client.gui.astral.Astral.*;

@Mixin(TitleScreen.class)
abstract class AstralTitleMixin extends Screen {
    @Shadow protected abstract Component getMultiplayerDisabledReason();
    @Unique private final Opening myriad$opening=new Opening();
    @Unique private TitleLayout myriad$layout;
    @Unique private int myriad$music=80;
    @Unique private int myriad$skipKey=Integer.MIN_VALUE;
    @Unique private boolean myriad$skipClick;
    @Unique private AstralButton myriad$default;
    protected AstralTitleMixin(Component title) { super(title); }

    @Unique private Button myriad$find(String id) {
        for(var c:children()) if (c instanceof Button b && b.getMessage().getString().equals(Component.translatable(id).getString())) return b;
        return null;
    }
    @Unique private AstralButton myriad$action(int row,Component name,Runnable action) {
        var l=myriad$layout;
        return addRenderableWidget(new AstralButton(l.left(),l.y(row),l.width(),l.height(),name,false,action));
    }
    @Unique private AstralButton myriad$tool(int x,int y,int size,String icon,Component text,Runnable action) {
        return addRenderableWidget(new AstralButton(x,y,size,size,text,false,icon,b->action.run()));
    }
    @Unique private void myriad$worlds(Button single) {
        if (Option.UI_LISTS.on()) minecraft.gui.setScreen(new WorldBrowser(this));
        else myriad$invoke(single);
    }
    @Unique private void myriad$invoke(Button b) {
        if(b.active) b.onPress(new KeyEvent(13,13,0));
    }
    @Inject(method="init",at=@At("TAIL"))
    private void myriad$init(CallbackInfo ci) {
        myriad$layout=null;
        myriad$default=null;
        if (!Astral.title() || width<300 || height<180) {
            myriad$opening.skip();
            return;
        }
        var multiplayer=myriad$find("menu.multiplayer");
        var single=myriad$find("menu.singleplayer");
        var realms=myriad$find("menu.online");
        var quit=myriad$find("menu.quit");
        if(multiplayer==null || single==null || realms==null || quit==null) {
            myriad$opening.skip();
            return;
        }
        var l=myriad$layout=TitleLayout.of(width,height);
        int s=l.toolbar(),gap=s+3,margin=Math.max(5,s/2);
        int topX=width-margin-3*gap, bottom=height-s-margin/2;
        int extra=0;
        for(var child:List.copyOf(children())) {
            if (child instanceof FriendsButton friends) {
                friends.setRectangle(s,s,topX-gap,margin);
                AstralButton.style(friends);
                extra++;
            } else if(child instanceof PlainTextButton credits) {
                removeWidget(credits);
                myriad$tool(margin,bottom,s,"gem",credits.getMessage(),()->myriad$invoke(credits));
            } else if(child==multiplayer || child==single || child==realms || child==quit ||
                    child instanceof SpriteIconButton || child==myriad$find("menu.options")) removeWidget(child);
            else if (child instanceof AbstractWidget other) {
                other.setPosition(Math.max(0,topX-gap*(++extra)-other.getWidth()),margin);
            }
        }
        var multi=myriad$action(0,multiplayer.getMessage(),()->myriad$invoke(multiplayer));
        var solo=myriad$action(1,single.getMessage(),()->myriad$worlds(single));
        myriad$action(2,text("archive"),()->minecraft.gui.setScreen(new HeroArchiveScreen(this)));
        var online=myriad$action(3,realms.getMessage(),()->myriad$invoke(realms));
        int settings=4;
        if(TrialClient.enabled()) {
            myriad$action(4,TrialClient.entry(),()->TrialClient.open(this));
            settings++;
        }
        myriad$action(settings,Component.translatable("menu.options"),()->minecraft.gui.setScreen(new ThemeScreen(this)));
        myriad$action(settings+1,quit.getMessage(),()->myriad$invoke(quit));
        multi.active=multiplayer.active;
        online.active=realms.active;
        Component reason=getMultiplayerDisabledReason();
        if(reason!=null) {
            multi.setTooltip(Tooltip.create(reason));
            online.setTooltip(Tooltip.create(reason));
        }
        int q=l.height()-2,qx=l.left()+l.width()+4;
        addRenderableWidget(new AstralButton(qx,l.y(2),Math.min(l.width(),width-qx-8),l.height(),
                RealmJournalScreen.t("title"),false,()->minecraft.gui.setScreen(new RealmJournalScreen(this))));
        var server = multi.active ? ReturnTargets.server(minecraft) : null;
        if (server != null) myriad$tool(qx,l.y(0)+1,q,"play",text("target",text("reconnect"),server.name),
                ()->ReturnTargets.reconnect(this,server,()->myriad$invoke(multiplayer)));
        String world = ReturnTargets.world(minecraft);
        if (world != null) ReturnTargets.describeWorld(minecraft, this, world, myriad$tool(qx,l.y(1)+1,q,"play",text("target",text("continue"),world),()->{
            if(world.equals(ReturnTargets.world(minecraft))) minecraft.createWorldOpenFlows().openWorld(world,()->minecraft.gui.setScreen(this));
            else myriad$worlds(single);
        }));
        myriad$tool(topX,margin,s,"language",Component.translatable("options.language"),()->minecraft.gui.setScreen(
                new LanguageSelectScreen(this,minecraft.options,minecraft.getLanguageManager())));
        myriad$tool(topX+gap,margin,s,"accessibility",Component.translatable("options.accessibility"),()->
                minecraft.gui.setScreen(new AccessibilityOptionsScreen(this,minecraft.options)));
        myriad$tool(topX+2*gap,margin,s,"fullscreen",Component.translatable("options.fullscreen"),()->{
            minecraft.options.fullscreen().set(!minecraft.options.fullscreen().get());
            minecraft.options.save();
        });
        int replay=width-margin-s;
        var replayButton=myriad$tool(replay,bottom,s,"replay",text("replay"),myriad$opening::replay);
        if(!motion()) {
            replayButton.active=false;
            replayButton.setTooltip(Tooltip.create(text("opening.motion")));
        }
        myriad$tool(replay-gap,bottom,s,Option.MATCH_BGM.on()?"music":"muted",text("music"),()->{
            if (Option.MATCH_BGM.on()) { myriad$music=Option.MATCH_BGM.value(); Option.MATCH_BGM.set(0); }
            else Option.MATCH_BGM.set(myriad$music);
            rebuildWidgets();
        });
        int tw=Math.min(width/4,s*5);
        addRenderableWidget(new AstralButton(replay-gap*2-tw+s,bottom,tw,s,text("theme"),false,
                ()->minecraft.gui.setScreen(new ThemeScreen(this))));
        myriad$default=multi.active?multi:solo;
        myriad$opening.enter();
    }
    @Override protected void setInitialFocus() {
        if(myriad$default!=null) setInitialFocus(myriad$default);
        else super.setInitialFocus();
    }
    @Override public void mouseMoved(double x,double y) {
        super.mouseMoved(x,y);
        if (myriad$layout!=null && minecraft.getLastInputType().isKeyboard() && getChildAt(x,y).isPresent())
            minecraft.setLastInputType(net.minecraft.client.InputType.MOUSE);
    }
    @Inject(method="extractRenderState",at=@At("HEAD"),cancellable=true)
    private void myriad$render(GuiGraphicsExtractor g,int mx,int my,float dt,CallbackInfo ci) {
        var l=myriad$layout;
        if(l==null) return;
        ci.cancel();
        float opening=myriad$opening.frame();
        if(opening<6) {
            myriad$opening.draw(g,width,height,l,opening);
            return;
        }
        scene(g,"title",width,height);
        RealmJournalScreen.titleBackdrop(g,width,height);
        if(motion() && Option.UI_BACKGROUND.on()) {
            float t=(System.nanoTime()%900_000_000_000L)/1e9f;
            Opening.stars(g,width,height,t,Option.UI_PARTICLES.value()*Option.UI_QUALITY.value()/2);
        }
        g.fillGradient(0,height*83/100,width,height,0,0xe0080f20);
        if(width*9<height*15) {
            g.pose().pushMatrix().translate(0,height).rotate(-(float)Math.PI/2);
            g.fillGradient(0,0,height,width/2,0xea080f20,0);
            g.pose().popMatrix();
        }
        if(opening>=7) image(g,"logo",l.logoX(),l.logoY(),l.logoWidth(),l.logoWidth()*3/4);
        label(g,body(Component.literal("Minecraft "+net.minecraft.SharedConstants.getCurrentVersion().name()+"  /  Fabric")),
                l.toolbar()*2+width/8,height-l.toolbar()*3/4,width/4,Math.max(1,l.toolbar()*.042f),WHITE);
        // No hover sound or pointer tooltip from the controls under the moving logo.
        boolean pointer = opening>=7 && !(minecraft.getLastInputType().isKeyboard() && getFocused()!=null);
        super.extractRenderState(g,pointer ? mx : -1,pointer ? my : -1,dt);
        myriad$opening.draw(g,width,height,l,opening);
    }
    @Inject(method="mouseClicked",at=@At("HEAD"),cancellable=true)
    private void myriad$mouse(MouseButtonEvent e,boolean twice,CallbackInfoReturnable<Boolean> ci) {
        if(myriad$layout==null) return;
        boolean skipped=myriad$opening.skip();
        boolean second=Opening.consumeLoadingClick(e.button()) || twice && myriad$skipClick;
        myriad$skipClick=skipped;
        ci.setReturnValue(skipped || second || super.mouseClicked(e,twice));
    }
    @Override public boolean keyPressed(KeyEvent e) {
        if(myriad$layout!=null) {
            if(myriad$skipKey==e.key()) return true;
            // KeyboardHandler still calls Screen during a loading overlay, unlike MouseHandler.
            if(minecraft.gui.overlay() instanceof LoadingOverlay || myriad$opening.skip()) {
                myriad$skipKey=e.key();
                return true;
            }
        }
        return super.keyPressed(e);
    }
    @Override public boolean keyReleased(KeyEvent e) {
        if(myriad$skipKey==e.key()) {
            myriad$skipKey=Integer.MIN_VALUE;
            return true;
        }
        return super.keyReleased(e);
    }
    @Inject(method="removed",at=@At("HEAD"))
    private void myriad$dispose(CallbackInfo ci) {
        myriad$opening.skip();
        myriad$skipKey=Integer.MIN_VALUE;
        myriad$skipClick=false;
    }
}
