package com.myriad.client.gui.lobby;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishSearch;
import com.myriad.network.RoomProtocol.View;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.RoomClient.t;

/** The two room forms share the native editor and the panel's keyboard/scrollable dropdown. */
final class RoomPlayerPicker {
    private final boolean admin;
    private final View view;
    private final PolishSearch field;
    private final PolishButton button;
    private List<GameProfile> choices=List.of();
    private GameProfile exact,completion;
    private int ticks;

    RoomPlayerPicker(boolean admin,View view,PolishSearch field,PolishButton button) {
        this.admin=admin;
        this.view=view;
        this.field=field;
        this.button=button;
        refresh();
    }

    static List<GameProfile> matches(List<GameProfile> online,View view,boolean admin,String query) {
        String part=query.strip().toLowerCase(Locale.ROOT);
        return online.stream()
                .filter(p->admin || !p.id().equals(view.owner()) && view.self(p.id())==null)
                .filter(p->p.name().toLowerCase(Locale.ROOT).contains(part))
                .sorted(Comparator.comparing((GameProfile p)->!p.name().toLowerCase(Locale.ROOT).startsWith(part))
                        .thenComparing(GameProfile::name,String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    void tick() {
        if (++ticks%10==0 && !Dropdown.active(Minecraft.getInstance().gui.screen())) refresh();
    }

    void refresh() {
        var connection=Minecraft.getInstance().getConnection();
        var online=connection==null ? List.<GameProfile>of() :
                connection.getListedOnlinePlayers().stream().map(info->info.getProfile()).toList();
        String query=field.getValue().strip();
        choices=matches(online,view,admin,query);
        exact=choices.stream().filter(p->p.name().equalsIgnoreCase(query)).findFirst().orElse(null);
        // Once a name is selected, reopening the list lets the user change it without clearing it.
        boolean showAll=query.isEmpty() || exact!=null || admin && query.length()==36;
        completion=!showAll && choices.size()==1?choices.getFirst():null;
        if (showAll && !query.isEmpty()) choices=matches(online,view,admin,"");
        button.active=!choices.isEmpty();
        button.setMessage(button.active ? t(showAll?"players":"matches",choices.size())
                : t(showAll?"noPlayers":"noMatches"));
    }

    GameProfile selected() { return exact; }

    void open() {
        refresh();
        var rows=choices;
        Dropdown.open(button,rows.size(),exact==null?-1:rows.indexOf(exact),i->Component.literal(rows.get(i).name()),i->{
            var screen=Minecraft.getInstance().gui.screen();
            if (screen!=null && screen.children().contains(field)) field.setValue(rows.get(i).name());
        });
    }

    boolean key(int key) {
        if (!field.isFocused()) return false;
        if (key==InputConstants.KEY_DOWN) { open(); return true; }
        if (key!=InputConstants.KEY_RETURN && key!=InputConstants.KEY_NUMPADENTER) return false;
        if (completion!=null) field.setValue(completion.name());
        else open();
        return true;
    }
}
