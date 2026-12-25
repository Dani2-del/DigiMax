package com.Juegos.Juegos.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import com.Juegos.Juegos.model.CategoriaJuego;
import com.Juegos.Juegos.model.PlataformaJuego;
import com.Juegos.Juegos.model.TarjetaJuego;
import com.Juegos.Juegos.model.TipoProductoJuego;
import com.Juegos.Juegos.repository.TarjetaJuegoRepository;

@Service
public class CatalogoJuegosService {
    private static final BigDecimal PRECIO_MAXIMO = new BigDecimal("2000000");
    private static final String GLOBAL = "Global";
    private final TarjetaJuegoRepository tarjetas;
    private final Clock clock;

    public CatalogoJuegosService(TarjetaJuegoRepository tarjetas, Clock clock) {
        this.tarjetas = tarjetas;
        this.clock = clock;
    }

    public List<TarjetaJuego> activas() {
        return tarjetas.findByActivoTrueOrderByPlataformaAscPrecioCopAsc();
    }
    public Optional<TarjetaJuego> buscar(String id) { return tarjetas.findById(id); }
    public List<TarjetaJuego> todas() {
        return tarjetas.findAll().stream().sorted(java.util.Comparator
                .comparing(TarjetaJuego::getTipoProducto)
                .thenComparing(TarjetaJuego::getPlataforma)
                .thenComparing(TarjetaJuego::getPrecioCop)).toList();
    }

    public TarjetaJuego actualizar(String id, BigDecimal precioCop, boolean activo) {
        TarjetaJuego tarjeta = tarjetas.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("No se encontró el producto seleccionado."));
        validarPrecio(precioCop);
        tarjeta.setPrecioCop(precioCop.setScale(2, RoundingMode.HALF_UP));
        tarjeta.setActivo(activo);
        tarjeta.setActualizadaEn(LocalDateTime.now(clock));
        return tarjetas.save(tarjeta);
    }

    public TarjetaJuego agregarJuego(String nombre, String descripcion, PlataformaJuego plataforma,
            CategoriaJuego categoria, BigDecimal precioCop, byte[] imagenBytes, String imagenContentType) {
        if (!StringUtils.hasText(nombre) || nombre.trim().length() > 120)
            throw new IllegalArgumentException("Escribe un nombre de hasta 120 caracteres.");
        if (!StringUtils.hasText(descripcion) || descripcion.trim().length() > 280)
            throw new IllegalArgumentException("Escribe una descripción de hasta 280 caracteres.");
        if (plataforma == null || categoria == null)
            throw new IllegalArgumentException("Selecciona una plataforma y una categoría.");
        validarPrecio(precioCop);
        if (imagenBytes == null || imagenBytes.length == 0 || imagenBytes.length > 5 * 1024 * 1024)
            throw new IllegalArgumentException("La portada debe ser una imagen de hasta 5 MB.");
        if (!List.of("image/jpeg", "image/png", "image/webp").contains(imagenContentType))
            throw new IllegalArgumentException("La portada debe estar en formato JPG, PNG o WEBP.");
        if (!coincideContenidoImagen(imagenBytes, imagenContentType))
            throw new IllegalArgumentException("El archivo no coincide con el formato de imagen seleccionado.");

        TarjetaJuego producto = new TarjetaJuego();
        producto.setId("custom-" + UUID.randomUUID());
        producto.setTipoProducto(TipoProductoJuego.JUEGO_DIGITAL);
        producto.setPlataforma(plataforma);
        producto.setNombre(nombre.trim());
        producto.setDescripcion(descripcion.trim());
        producto.setRegion(GLOBAL);
        producto.setPrecioCop(precioCop);
        producto.setGenero(categoria.getNombre());
        producto.setCategoria(categoria);
        producto.setPlataformasDisponibles(plataforma.getNombre());
        producto.setImagenBytes(imagenBytes);
        producto.setImagenContentType(imagenContentType);
        producto.setPortadaUrl("/imagenes/juegos/" + producto.getId());
        producto.setActivo(true);
        producto.setActualizadaEn(LocalDateTime.now(clock));
        return tarjetas.insert(producto);
    }

    /** Semilla idempotente: rellena los campos nuevos sin pisar precio ni disponibilidad existentes. */
    public int sembrarCatalogo() {
        List<TarjetaJuego> defaults = productosIniciales();
        int creadas = 0;
        for (TarjetaJuego base : defaults) {
            TarjetaJuego actual = tarjetas.findById(base.getId()).orElse(null);
            if (actual == null) {
                base.setActualizadaEn(LocalDateTime.now(clock));
                tarjetas.insert(base);
                creadas++;
                continue;
            }
            actual.setTipoProducto(base.getTipoProducto());
            actual.setPlataforma(base.getPlataforma());
            actual.setNombre(base.getNombre());
            actual.setDescripcion(base.getDescripcion());
            actual.setRegion(GLOBAL);
            actual.setMonedaValor(base.getMonedaValor());
            actual.setValorTarjeta(base.getValorTarjeta());
            actual.setPortadaUrl(base.getPortadaUrl());
            actual.setGenero(base.getGenero());
            actual.setCategoria(base.getCategoria());
            actual.setPlataformasDisponibles(base.getPlataformasDisponibles());
            actual.setDestacado(base.isDestacado());
            if (actual.getPrecioCop() == null) actual.setPrecioCop(base.getPrecioCop());
            actual.setActualizadaEn(LocalDateTime.now(clock));
            tarjetas.save(actual);
        }
        return creadas;
    }

    private List<TarjetaJuego> productosIniciales() {
        return List.of(
                producto("steam-5-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.STEAM,
                        "Steam Wallet · 5 USD", "Saldo digital Steam Wallet", "USD", "5", "22000", null, null, false),
                producto("steam-10-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.STEAM,
                        "Steam Wallet · 10 USD", "Saldo digital Steam Wallet", "USD", "10", "43000", null, null, true),
                producto("steam-20-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.STEAM,
                        "Steam Wallet · 20 USD", "Saldo digital Steam Wallet", "USD", "20", "85000", null, null, false),
                producto("psn-10-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.PLAYSTATION,
                        "PlayStation Store · 10 USD", "Saldo digital PlayStation Store", "USD", "10", "45000", null, null, false),
                producto("psn-25-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.PLAYSTATION,
                        "PlayStation Store · 25 USD", "Saldo digital PlayStation Store", "USD", "25", "108000", null, null, true),
                producto("xbox-10-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.XBOX,
                        "Xbox Gift Card · 10 USD", "Saldo digital Xbox", "USD", "10", "44000", null, null, false),
                producto("xbox-25-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.XBOX,
                        "Xbox Gift Card · 25 USD", "Saldo digital Xbox", "USD", "25", "106000", null, null, false),
                producto("nintendo-10-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.NINTENDO,
                        "Nintendo eShop · 10 USD", "Saldo digital Nintendo eShop", "USD", "10", "46000", null, null, false),
                producto("nintendo-20-us", TipoProductoJuego.TARJETA_REGALO, PlataformaJuego.NINTENDO,
                        "Nintendo eShop · 20 USD", "Saldo digital Nintendo eShop", "USD", "20", "90000", null, null, false),

                juego("game-cyberpunk-2077", PlataformaJuego.STEAM, "Cyberpunk 2077",
                        "RPG de mundo abierto · CD PROJEKT RED", "108000",
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/1091500/e9047d8ec47ae3d94bb8b464fb0fc9e9972b4ac7/header.jpg?t=1794474878", "Rol y acción", true),
                juego("game-elden-ring", PlataformaJuego.STEAM, "ELDEN RING",
                        "Aventura de acción · FromSoftware", "156000",
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/1245620/header.jpg?t=1790290043", "Acción RPG", true),
                juego("game-baldurs-gate-3", PlataformaJuego.STEAM, "Baldur’s Gate 3",
                        "RPG de fantasía · Larian Studios", "152000",
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/1086940/48a2fcbda8565bb45025e98fd8ebde8a7203f6a0/header.jpg?t=1797422384", "RPG", true),
                juego("game-red-dead-redemption-2", PlataformaJuego.STEAM, "Red Dead Redemption 2",
                        "Aventura de mundo abierto · Rockstar Games", "76000",
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/1174180/header.jpg?t=1759502961", "Aventura", true),
                juego("game-grand-theft-auto-v", PlataformaJuego.EPIC, "Grand Theft Auto V Enhanced",
                        "Acción y mundo abierto · Rockstar Games", "69000",
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/3240220/header.jpg?t=1781187782", "Mundo abierto", true),
                juego("game-hogwarts-legacy", PlataformaJuego.EPIC, "Hogwarts Legacy",
                        "Aventura de mundo abierto · Warner Bros. Games", "88000",
                        "https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/990080/be2971b1023bccb04f993887d70ef4d2060262cf/header.jpg?t=1790708992", "Aventura", false),
                juego("game-witcher-3", PlataformaJuego.STEAM, "The Witcher 3: Wild Hunt",
                        "RPG de mundo abierto · CD PROJEKT RED", "42000",
                        "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/292030/4b5b1ba5061b8a992cc69ac58b4245434edb4296/header.jpg?t=1797005586", "RPG", false),
                juego("game-hollow-knight-silksong", PlataformaJuego.STEAM, "Hollow Knight: Silksong",
                        "Acción y aventura · Team Cherry", "59000",
                        "https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/1030300/825cc71ed73a41c2c172be2ed8c4d970838a4720/header.jpg?t=1797001238", "Metroidvania", false),

                juegoMulti("game-last-of-us-part-1", PlataformaJuego.STEAM, "The Last of Us Part I",
                        "Aventura narrativa · Naughty Dog", "139000", steamCover("1888930"), "Acción y aventura", true, "Steam · PlayStation 5 · PC"),
                juegoMulti("game-last-of-us-part-2", PlataformaJuego.STEAM, "The Last of Us Part II Remastered",
                        "Aventura narrativa · Naughty Dog", "159000", steamCover("2531310"), "Acción y aventura", true, "Steam · PlayStation 5 · PC"),
                juegoMulti("game-uncharted-legacy", PlataformaJuego.STEAM, "UNCHARTED: Legacy of Thieves Collection",
                        "Aventura cinematográfica · Naughty Dog", "99000", steamCover("1659420"), "Aventura", true, "Steam · PlayStation 5 · PC"),
                juegoMulti("game-minecraft", PlataformaJuego.XBOX, "Minecraft: Java & Bedrock Edition",
                        "Construcción y supervivencia · Mojang Studios", "89000", "https://www.minecraft.net/content/dam/minecraftnet/games/minecraft/key-art/Hero-Image_Vanilla_Standard_1200x675.jpg", "Sandbox", true, "Xbox · PlayStation · Nintendo Switch · PC"),
                juegoMulti("game-gta-vi", PlataformaJuego.XBOX, "Grand Theft Auto VI",
                        "Acción y mundo abierto · Rockstar Games", "299000", "https://www.rockstargames.com/VI/_next/image?url=%2FVI%2Fimages%2Fshare.png&w=1920&q=75", "Mundo abierto", true, "Xbox Series X|S · PlayStation 5"),
                juegoMulti("game-halo-mcc", PlataformaJuego.XBOX, "Halo: The Master Chief Collection",
                        "Colección de campañas · Xbox Game Studios", "79000", steamCover("976730"), "Acción y ciencia ficción", true, "Xbox · Steam · PC"),

                juegoMulti("lego-star-wars-skywalker", PlataformaJuego.STEAM, "LEGO Star Wars: The Skywalker Saga",
                        "Aventura LEGO · Warner Bros. Games", "119000", steamCover("920210"), "Aventura", true, "Steam · Epic Games · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-marvel-super-heroes", PlataformaJuego.STEAM, "LEGO Marvel Super Heroes",
                        "Aventura LEGO · Warner Bros. Games", "49000", steamCover("249130"), "Acción y aventura", true, "Steam · Xbox · PlayStation"),
                juegoMulti("lego-marvel-super-heroes-2", PlataformaJuego.STEAM, "LEGO Marvel Super Heroes 2",
                        "Aventura LEGO · Warner Bros. Games", "59000", steamCover("647830"), "Acción y aventura", false, "Steam · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-dc-super-villains", PlataformaJuego.STEAM, "LEGO DC Super-Villains",
                        "Aventura LEGO · Warner Bros. Games", "59000", steamCover("829110"), "Acción y aventura", false, "Steam · Epic Games · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-jurassic-world", PlataformaJuego.STEAM, "LEGO Jurassic World",
                        "Aventura LEGO · Warner Bros. Games", "39000", steamCover("352400"), "Aventura", false, "Steam · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-city-undercover", PlataformaJuego.STEAM, "LEGO City Undercover",
                        "Aventura LEGO · Warner Bros. Games", "39000", steamCover("578330"), "Mundo abierto", false, "Steam · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-harry-potter", PlataformaJuego.STEAM, "LEGO Harry Potter: Years 1-4",
                        "Aventura LEGO · Warner Bros. Games", "49000", steamCover("21130"), "Aventura", false, "Steam · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-lord-of-rings", PlataformaJuego.STEAM, "LEGO The Lord of the Rings",
                        "Aventura LEGO · Warner Bros. Games", "39000", steamCover("214510"), "Aventura", false, "Steam · Xbox · PlayStation"),
                juegoMulti("lego-hobbit", PlataformaJuego.STEAM, "LEGO The Hobbit",
                        "Aventura LEGO · Warner Bros. Games", "39000", steamCover("267530"), "Aventura", false, "Steam · Xbox · PlayStation"),
                juegoMulti("lego-incredibles", PlataformaJuego.STEAM, "LEGO The Incredibles",
                        "Aventura LEGO · Warner Bros. Games", "49000", steamCover("818320"), "Aventura", false, "Steam · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-ninjago", PlataformaJuego.STEAM, "The LEGO NINJAGO Movie Video Game",
                        "Aventura LEGO · Warner Bros. Games", "39000", steamCover("640590"), "Acción y aventura", false, "Steam · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-batman", PlataformaJuego.STEAM, "LEGO Batman: The Videogame",
                        "Aventura LEGO · Warner Bros. Games", "29000", steamCover("21000"), "Acción y aventura", false, "Steam · Xbox · PlayStation"),
                juegoMulti("lego-batman-2", PlataformaJuego.STEAM, "LEGO Batman 2: DC Super Heroes",
                        "Aventura LEGO · Warner Bros. Games", "39000", steamCover("213330"), "Acción y aventura", false, "Steam · Xbox · PlayStation"),
                juegoMulti("lego-batman-3", PlataformaJuego.STEAM, "LEGO Batman 3: Beyond Gotham",
                        "Aventura LEGO · Warner Bros. Games", "39000", steamCover("313690"), "Acción y aventura", false, "Steam · Xbox · PlayStation · Nintendo Switch"),
                juegoMulti("lego-indiana-jones", PlataformaJuego.STEAM, "LEGO Indiana Jones: The Original Adventures",
                        "Aventura LEGO · Warner Bros. Games", "29000", steamCover("32330"), "Aventura", false, "Steam · Xbox · PlayStation"),
                juegoMulti("lego-worlds", PlataformaJuego.STEAM, "LEGO Worlds",
                        "Construcción y exploración LEGO · Warner Bros. Games", "39000", steamCover("332310"), "Sandbox", false, "Steam · Xbox · PlayStation · Nintendo Switch"),

                juegoMulti("mario-kart-8-deluxe", PlataformaJuego.NINTENDO, "Mario Kart 8 Deluxe",
                        "Carreras · Nintendo", "149000", "https://assets.nintendo.com/image/upload/ar_16:9,b_auto,c_lpad,w_1200/b_rgb:ffffff/v1/ncom/en_US/games/switch/m/mario-kart-8-deluxe-switch/hero", "Carreras", true, "Nintendo Switch · Nintendo Switch 2"),
                juegoMulti("new-super-mario-bros-u-deluxe", PlataformaJuego.NINTENDO, "New Super Mario Bros. U Deluxe",
                        "Plataformas · Nintendo", "139000", "https://assets.nintendo.com/image/upload/ar_16:9,b_auto,c_lpad,w_1200/b_rgb:ffffff/v1/ncom/en_US/games/switch/n/new-super-mario-bros-u-deluxe-switch/hero", "Plataformas", false, "Nintendo Switch · Nintendo Switch 2"),
                juegoMulti("super-mario-odyssey", PlataformaJuego.NINTENDO, "Super Mario Odyssey",
                        "Aventura de plataformas · Nintendo", "149000", "https://assets.nintendo.com/image/upload/ar_16:9,b_auto,c_lpad,w_1200/b_rgb:ffffff/v1/ncom/en_US/games/switch/s/super-mario-odyssey-switch/hero", "Plataformas", true, "Nintendo Switch · Nintendo Switch 2"),
                juegoMulti("zelda-breath-of-the-wild", PlataformaJuego.NINTENDO, "The Legend of Zelda: Breath of the Wild",
                        "Aventura de mundo abierto · Nintendo", "159000", "https://assets.nintendo.com/image/upload/ar_16:9,b_auto,c_lpad,w_1200/b_rgb:ffffff/v1/ncom/en_US/games/switch/t/the-legend-of-zelda-breath-of-the-wild-switch/hero", "Aventura", true, "Nintendo Switch · Nintendo Switch 2"),
                juegoMulti("zelda-tears-of-the-kingdom", PlataformaJuego.NINTENDO, "The Legend of Zelda: Tears of the Kingdom",
                        "Aventura de mundo abierto · Nintendo", "179000", "https://assets.nintendo.com/image/upload/ar_16:9,b_auto,c_lpad,w_1200/b_rgb:ffffff/v1/ncom/en_US/games/switch/t/the-legend-of-zelda-tears-of-the-kingdom-switch/hero", "Aventura", true, "Nintendo Switch · Nintendo Switch 2"),

                moneda("fortnite-vbucks-1000", PlataformaJuego.FORTNITE, "Fortnite · 1.000 Pavos",
                        "Tarjeta de moneda virtual para la demostración", "PAVOS", "1000", "32000",
                        "https://cdn1.epicgames.com/offer/fn/FNECO_32-00_VbuckStoreArtUpdate_2800_EGS_2560x1440_2560x1440-eb1953342c1007d14b5c50113549ad83", true),
                moneda("fortnite-vbucks-2800", PlataformaJuego.FORTNITE, "Fortnite · 2.800 Pavos",
                        "Tarjeta de moneda virtual para la demostración", "PAVOS", "2800", "79000",
                        "https://cdn1.epicgames.com/offer/fn/FNECO_32-00_VbuckStoreArtUpdate_2800_EGS_2560x1440_2560x1440-eb1953342c1007d14b5c50113549ad83", true),
                moneda("fortnite-vbucks-5000", PlataformaJuego.FORTNITE, "Fortnite · 5.000 Pavos",
                        "Tarjeta de moneda virtual para la demostración", "PAVOS", "5000", "129000",
                        "https://cdn1.epicgames.com/offer/fn/FNECO_32-00_VbuckStoreArtUpdate_2800_EGS_2560x1440_2560x1440-eb1953342c1007d14b5c50113549ad83", false),
                moneda("roblox-robux-400", PlataformaJuego.ROBLOX, "Roblox · 400 Robux",
                        "Tarjeta de moneda virtual para la demostración", "ROBUX", "400", "22000",
                        "https://i5.walmartimages.com/seo/Roblox-50-Gift-Card-Physical-Exclusive-Virtual-Item_379c1fb9-cae6-48f3-89e1-81082b270004.ea5c207ce55b4d150daff8ea7e82c697.png?odnBg=FFFFFF&odnHeight=640&odnWidth=640", true),
                moneda("roblox-robux-800", PlataformaJuego.ROBLOX, "Roblox · 800 Robux",
                        "Tarjeta de moneda virtual para la demostración", "ROBUX", "800", "42000",
                        "https://i5.walmartimages.com/seo/Roblox-50-Gift-Card-Physical-Exclusive-Virtual-Item_379c1fb9-cae6-48f3-89e1-81082b270004.ea5c207ce55b4d150daff8ea7e82c697.png?odnBg=FFFFFF&odnHeight=640&odnWidth=640", false),
                moneda("roblox-robux-1700", PlataformaJuego.ROBLOX, "Roblox · 1.700 Robux",
                        "Tarjeta de moneda virtual para la demostración", "ROBUX", "1700", "85000",
                        "https://i5.walmartimages.com/seo/Roblox-50-Gift-Card-Physical-Exclusive-Virtual-Item_379c1fb9-cae6-48f3-89e1-81082b270004.ea5c207ce55b4d150daff8ea7e82c697.png?odnBg=FFFFFF&odnHeight=640&odnWidth=640", false));
    }

    private TarjetaJuego juego(String id, PlataformaJuego plataforma, String nombre, String descripcion,
            String precioCop, String portadaUrl, String genero, boolean destacado) {
        return producto(id, TipoProductoJuego.JUEGO_DIGITAL, plataforma, nombre, descripcion,
                null, null, precioCop, portadaUrl, genero, destacado);
    }

    private TarjetaJuego juegoMulti(String id, PlataformaJuego plataforma, String nombre, String descripcion,
            String precioCop, String portadaUrl, String genero, boolean destacado, String plataformasDisponibles) {
        TarjetaJuego producto = juego(id, plataforma, nombre, descripcion, precioCop, portadaUrl, genero, destacado);
        producto.setPlataformasDisponibles(plataformasDisponibles);
        return producto;
    }

    private String steamCover(String appId) {
        return "https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/" + appId + "/header.jpg";
    }

    private TarjetaJuego moneda(String id, PlataformaJuego plataforma, String nombre, String descripcion,
            String moneda, String valor, String precioCop, String portadaUrl, boolean destacado) {
        return producto(id, TipoProductoJuego.MONEDA_VIRTUAL, plataforma, nombre, descripcion,
                moneda, valor, precioCop, portadaUrl, "Moneda virtual", destacado);
    }

    private TarjetaJuego producto(String id, TipoProductoJuego tipo, PlataformaJuego plataforma,
            String nombre, String descripcion, String moneda, String valor, String precioCop,
            String portadaUrl, String genero, boolean destacado) {
        TarjetaJuego producto = new TarjetaJuego();
        producto.setId(id);
        producto.setTipoProducto(tipo);
        producto.setPlataforma(plataforma);
        producto.setNombre(nombre);
        producto.setDescripcion(descripcion);
        producto.setRegion(GLOBAL);
        producto.setMonedaValor(moneda);
        producto.setValorTarjeta(valor == null ? null : new BigDecimal(valor));
        producto.setPrecioCop(new BigDecimal(precioCop));
        producto.setPortadaUrl(portadaUrl);
        producto.setGenero(genero);
        producto.setCategoria(categoriaDesdeGenero(genero));
        producto.setPlataformasDisponibles(plataforma.getNombre());
        producto.setDestacado(destacado);
        producto.setActivo(true);
        return producto;
    }

    private CategoriaJuego categoriaDesdeGenero(String genero) {
        if (!StringUtils.hasText(genero)) return CategoriaJuego.OTROS;
        String valor = genero.toLowerCase(Locale.ROOT);
        if (valor.contains("terror") || valor.contains("horror")) return CategoriaJuego.TERROR;
        if (valor.contains("carrera")) return CategoriaJuego.CARRERAS;
        if (valor.contains("rpg") || valor.contains("rol")) return CategoriaJuego.RPG;
        if (valor.contains("plataforma") || valor.contains("metroidvania")) return CategoriaJuego.PLATAFORMAS;
        if (valor.contains("sandbox") || valor.contains("construcci")) return CategoriaJuego.SANDBOX;
        if (valor.contains("deporte") || valor.contains("futbol")) return CategoriaJuego.DEPORTES;
        if (valor.contains("aventura") || valor.contains("mundo abierto")) return CategoriaJuego.AVENTURA;
        if (valor.contains("acci")) return CategoriaJuego.ACCION;
        return CategoriaJuego.OTROS;
    }

    private boolean coincideContenidoImagen(byte[] bytes, String contentType) {
        if ("image/jpeg".equals(contentType)) return bytes.length > 2 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8;
        if ("image/png".equals(contentType)) {
            byte[] firma = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
            if (bytes.length < firma.length) return false;
            for (int i = 0; i < firma.length; i++) if (bytes[i] != firma[i]) return false;
            return true;
        }
        return bytes.length > 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
    }

    static void validarPrecio(BigDecimal precio) {
        if (precio == null || precio.compareTo(BigDecimal.ZERO) <= 0 || precio.compareTo(PRECIO_MAXIMO) > 0) {
            throw new IllegalArgumentException("El precio debe ser mayor que cero y no superar $2.000.000 COP.");
        }
    }
}
