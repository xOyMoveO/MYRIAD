package com.myriad.client.state;

import com.google.gson.Gson;
import com.myriad.client.state.MatchHistory.Game;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Account and server scope come exclusively from the owning MatchHistory. */
public final class PlayerContacts {
    public record Player(UUID id,String name,String role,boolean ally) {}
    private record Book(int version,Map<UUID,String> names,Map<UUID,String> blocked) {
        Book { if (blocked==null) blocked=Map.of(); }
    }
    private static final Gson JSON=new Gson();
    private final Map<UUID,String> favorites=new LinkedHashMap<>();
    private final Map<UUID,String> blocked=new LinkedHashMap<>();
    private final Path file;
    private boolean readOnly;

    public PlayerContacts(MatchHistory archive) {
        file=archive.contactFile();
        try {
            if (Files.exists(file)) {
                var book=read(file);
                favorites.putAll(book.names());
                blocked.putAll(book.blocked());
            }
        } catch (RuntimeException | IOException invalid) { readOnly=true; }
    }

    private static Book read(Path path) throws IOException {
        if (Files.size(path)>1048576) throw new IOException("Oversized contacts");
        var book=JSON.fromJson(Files.readString(path),Book.class);
        if (book.version()!=1 || java.util.stream.Stream.concat(book.names().entrySet().stream(),book.blocked().entrySet().stream()).anyMatch(e->e.getKey()==null || e.getValue()==null
                || e.getValue().isBlank() || e.getValue().length()>64)) throw new IOException("Unsupported contacts");
        return book;
    }
    public boolean readOnly() {return readOnly;}
    public boolean favorite(UUID id) {return favorites.containsKey(id);}
    public List<Player> favorites() {
        return favorites.entrySet().stream().map(e->new Player(e.getKey(),e.getValue(),"",false)).toList();
    }
    public boolean blocked(UUID id) {return blocked.containsKey(id);}
    public List<Player> blocked() {
        return blocked.entrySet().stream().map(e->new Player(e.getKey(),e.getValue(),"",false)).toList();
    }
    public boolean block(UUID id,String name) {return change(id,name,true);}
    public boolean toggle(UUID id,String name) {return change(id,name,false);}
    private boolean change(UUID id,String name,boolean block) {
        if (readOnly || id==null || name==null || name.isBlank() || name.length()>64) return false;
        var target=block?blocked:favorites;
        var next = new LinkedHashMap<>(target);
        if (next.remove(id)==null) next.put(id,name);
        var replacement=new Book(1,block?favorites:next,block?next:blocked);
        try {
            Files.createDirectories(file.getParent());
            if (Files.exists(file) && !read(file).equals(new Book(1,favorites,blocked))) return false;
            Path temp=Files.createTempFile(file.getParent(),"people-",".tmp");
            try {
                Files.writeString(temp,JSON.toJson(replacement));
                if (!read(temp).equals(replacement)) return false;
                Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                target.clear();
                target.putAll(next);
                return true;
            } finally { Files.deleteIfExists(temp); }
        } catch (IOException | RuntimeException ex) { return false; }
    }

    public static List<Player> recent(List<Game> input) {
        var players=new LinkedHashMap<UUID,Player>();
        var seen=new HashSet<UUID>();
        for (Game game:input.stream().sorted(Comparator.comparingLong(Game::received).reversed()).toList()) {
            if (!seen.add(game.report().round())) continue;
            for (int i=0;i<game.sheet().entries().size();i++) {
                var row=game.sheet().entries().get(i);
                var id=game.report().seats().get(i).id();
                if (id==null || row.ai() || id.equals(game.report().seats().get(game.report().self()).id())) continue;
                players.putIfAbsent(id,new Player(id,row.name(),row.character(),row.faction().equals(game.self().faction())));
                if (players.size()==10) return List.copyOf(players.values());
            }
        }
        return List.copyOf(players.values());
    }
}
