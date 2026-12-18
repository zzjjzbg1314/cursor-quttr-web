package com.example.cursorquitterweb.communityseed;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 40 位全球拟真社区种子人设目录：
 * - 严格按 60% 英文（24 位：美/英/加/澳/南非/菲）+ 40% 多语种（16 位：德/西/葡/法/意/韩/日/荷/波）配比；
 * - 网名彻底打散为 6 种真实注册分布（单名、名+姓首字母、匿名词、带数字、本国母语名、少量下划线）；
 * - toneNotes 仅描述性格与说话节奏，不写死单一建议套路，避免跨帖复读同一招。
 */
public final class SeedPersonaCatalog {

    /**
     * 官方 AI 戒色导师 Kiko 固定身份常量（全语言通用，不再冒充普通随机路人）。
     */
    public static final String KIKO_MENTOR_KEY = "official_kiko_mentor";
    public static final UUID KIKO_MENTOR_USER_ID =
        UUID.nameUUIDFromBytes("quitter-official-kiko-mentor-v1".getBytes(StandardCharsets.UTF_8));
    public static final String KIKO_DEFAULT_NICKNAME = "Kiko";
    // 透明底 Kiko 宇宙机器人高清 PNG（已通过双写头像接口同步至海外 R2 nofaponline.us 与国内 OSS image.kejiapi.cn）
    public static final String KIKO_DEFAULT_AVATAR_URL = "https://nofaponline.us/user/20261219012733_7cbc1543.png";
    public static final String KIKO_DEFAULT_EMOJI_COUNTRY = "\u2728";

    public static final class PersonaDefinition {
        private final String personaKey;
        private final UUID userId;
        private final String nickname;
        private final String countryCode;
        private final String emojiCountry;
        private final String languageCode;
        private final String archetype;
        private final String toneNotes;
        private final int age;
        private final int timezoneOffsetHours;
        private final int initialStreakDays;
        private final int initialBestRecord;
        private final int initialRestartCount;
        private final String quitReason;

        public PersonaDefinition(String personaKey,
                                 String nickname,
                                 String countryCode,
                                 String emojiCountry,
                                 String languageCode,
                                 String archetype,
                                 String toneNotes,
                                 int age,
                                 int timezoneOffsetHours,
                                 int initialStreakDays,
                                 int initialBestRecord,
                                 int initialRestartCount,
                                 String quitReason) {
            this.personaKey = personaKey;
            this.userId = UUID.nameUUIDFromBytes(("quitter-community-seed-v2:" + personaKey).getBytes(StandardCharsets.UTF_8));
            this.nickname = nickname;
            this.countryCode = countryCode;
            this.emojiCountry = emojiCountry;
            this.languageCode = languageCode;
            this.archetype = archetype;
            this.toneNotes = toneNotes;
            this.age = age;
            this.timezoneOffsetHours = timezoneOffsetHours;
            this.initialStreakDays = initialStreakDays;
            this.initialBestRecord = Math.max(initialStreakDays, initialBestRecord);
            this.initialRestartCount = initialRestartCount;
            this.quitReason = quitReason;
        }

        public String getPersonaKey() { return personaKey; }
        public UUID getUserId() { return userId; }
        public String getNickname() { return nickname; }
        public String getCountryCode() { return countryCode; }
        public String getEmojiCountry() { return emojiCountry; }
        public String getLanguageCode() { return languageCode; }
        public String getArchetype() { return archetype; }
        public String getToneNotes() { return toneNotes; }
        public int getAge() { return age; }
        public int getTimezoneOffsetHours() { return timezoneOffsetHours; }
        public int getInitialStreakDays() { return initialStreakDays; }
        public int getInitialBestRecord() { return initialBestRecord; }
        public int getInitialRestartCount() { return initialRestartCount; }
        public String getQuitReason() { return quitReason; }
    }

    private static final List<PersonaDefinition> ALL_PERSONAS = Collections.unmodifiableList(Arrays.asList(
        // ==================== 24 English Personas (60%) ====================
        // US (12) — 混合单名、名+姓缩写、匿名词、带数字、极少量下划线
        new PersonaDefinition("us_marcus_k", "Marcus", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "PRACTICAL_SHORT", "concise 1-3 sentence updates, grounded matter-of-fact tone, avoids exclamation marks",
            26, -5, 14, 29, 3, "want my focus and sleep back"),
        new PersonaDefinition("us_dan99", "dan99", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "STRUGGLING_NEWBIE", "casual lowercase sometimes, uses tbh/ngl naturally, candid about restless nights",
            22, -6, 3, 11, 5, "tired of wasting nights and feeling foggy"),
        new PersonaDefinition("us_tyler_b", "Tyler", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "BLUNT_BRO", "straightforward brotherly tone, direct and action-oriented, zero fluff",
            29, -8, 31, 47, 2, "better discipline and real relationship energy"),
        new PersonaDefinition("us_quietmind", "quietmind", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "QUIET_TRACKER", "calm, understated, notices small mental clarity shifts, dislikes dramatic slogans",
            31, -5, 22, 35, 1, "clearer mind and calmer mornings"),
        new PersonaDefinition("us_day1_again", "day1again", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "STRUGGLING_NEWBIE", "raw and self-honest, talks openly about stress or fatigue triggers, asks practical questions",
            21, -7, 1, 9, 6, "stop the guilt cycle"),
        new PersonaDefinition("us_sam_h", "Sam H.", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "EMPATHETIC_SUPPORT", "warm but grounded, speaks like a normal friend rather than a counselor",
            27, -5, 18, 24, 2, "rebuild self-respect"),
        new PersonaDefinition("us_nate_w", "nate_w", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "REFLECTIVE_VETERAN", "thoughtful and steady, shares calm observations from longer streaks without preaching",
            34, -6, 42, 61, 1, "show up better for my partner and work"),
        new PersonaDefinition("us_benji_r", "benji22", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "PRACTICAL_SHORT", "brief college-student cadence, casual punctuation, short sentences",
            20, -8, 6, 16, 4, "stop killing my study focus"),
        new PersonaDefinition("us_chris_v", "Chris M", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "BLUNT_BRO", "short pragmatic replies, skeptical of hype, focuses on boring consistency",
            28, -5, 9, 28, 3, "cut dopamine junk and get back on track"),
        new PersonaDefinition("us_alex_t", "Alex T", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "EMPATHETIC_SUPPORT", "relatable, talks honestly about weekend boredom and routine building",
            25, -6, 12, 19, 2, "stop numbing stress with screens"),
        new PersonaDefinition("us_jordan_m", "stilltrying", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "QUIET_TRACKER", "minimalist check-ins, prefers short observations over long stories",
            30, -8, 26, 40, 2, "consistent self-control"),
        new PersonaDefinition("us_kyle_04", "kyle04", "US", "\uD83C\uDDFA\uD83C\uDDF8", "en",
            "STRUGGLING_NEWBIE", "casual young adult voice, occasionally types lowercase, honest when mood feels rough",
            22, -5, 4, 13, 4, "regain confidence and motivation"),

        // GB (4)
        new PersonaDefinition("gb_ollie_uk", "Ollie", "GB", "\uD83C\uDDEC\uD83C\uDDE7", "en",
            "PRACTICAL_SHORT", "subtle British casual phrasing (mate, knackered, sorted lightly), dry and honest",
            24, 0, 11, 21, 3, "stop wasting evenings and sleep properly"),
        new PersonaDefinition("gb_callum_r", "Callum", "GB", "\uD83C\uDDEC\uD83C\uDDE7", "en",
            "REFLECTIVE_VETERAN", "steady realistic UK voice, down-to-earth about routines and setbacks",
            29, 0, 34, 52, 1, "clear head and better energy"),
        new PersonaDefinition("gb_harry_j", "harry.j", "GB", "\uD83C\uDDEC\uD83C\uDDE7", "en",
            "STRUGGLING_NEWBIE", "honest uni student tone, short and direct about tough days",
            21, 0, 2, 8, 5, "break the habit before graduation"),
        new PersonaDefinition("gb_ethan_ldn", "midnightwalk", "GB", "\uD83C\uDDEC\uD83C\uDDE7", "en",
            "EMPATHETIC_SUPPORT", "friendly, grounded, keeps comments brief and specific",
            27, 0, 16, 23, 2, "mental clarity at work"),

        // CA (3)
        new PersonaDefinition("ca_noah_to", "Noah", "CA", "\uD83C\uDDE8\uD83C\uDDE6", "en",
            "QUIET_TRACKER", "low-key Canadian tone, tracks sleep and morning energy calmly",
            26, -5, 19, 31, 2, "stay sharp and stop isolating"),
        new PersonaDefinition("ca_liam_ca", "Liam", "CA", "\uD83C\uDDE8\uD83C\uDDE6", "en",
            "PRACTICAL_SHORT", "short pragmatic tone, prefers concrete everyday routines over pep talks",
            24, -8, 8, 17, 3, "better sleep and discipline"),
        new PersonaDefinition("ca_owen_m", "owen_m", "CA", "\uD83C\uDDE8\uD83C\uDDE6", "en",
            "EMPATHETIC_SUPPORT", "easygoing, supportive without sounding dramatic or scripted",
            32, -5, 28, 44, 1, "be more present in daily life"),

        // AU (2)
        new PersonaDefinition("au_lachlan", "Lachlan", "AU", "\uD83C\uDDE6\uD83C\uDDFA", "en",
            "BLUNT_BRO", "relaxed Australian casual voice, direct and encouraging without fluff",
            25, 10, 15, 27, 2, "more drive and less brain fog"),
        new PersonaDefinition("au_jack_syd", "jack99", "AU", "\uD83C\uDDE6\uD83C\uDDFA", "en",
            "STRUGGLING_NEWBIE", "casual and brief, candid about post-shift fatigue and boredom",
            23, 10, 5, 12, 4, "get control of late nights"),

        // ZA (2) & PH (1)
        new PersonaDefinition("za_thabo", "Thabo", "ZA", "\uD83C\uDDFF\uD83C\uDDE6", "en",
            "EMPATHETIC_SUPPORT", "sincere, concise, grounded encouragement focused on ordinary daily wins",
            24, 2, 10, 20, 3, "discipline and self-respect"),
        new PersonaDefinition("za_dev_cpt", "dev_cpt", "ZA", "\uD83C\uDDFF\uD83C\uDDE6", "en",
            "PRACTICAL_SHORT", "focused on work habits and calm structure, brief dry sentences",
            28, 2, 23, 33, 2, "sharper focus for my career"),
        new PersonaDefinition("ph_miguel", "miguel03", "PH", "\uD83C\uDDF5\uD83C\uDDED", "en",
            "QUIET_TRACKER", "humble, short check-ins, relates strongly to study fatigue and late nights",
            22, 8, 7, 15, 3, "stop letting urges ruin my mornings"),

        // ==================== 16 Multi-Language Personas (40%) ====================
        // DE / AT (3)
        new PersonaDefinition("de_lukas_m", "Lukas", "DE", "\uD83C\uDDE9\uD83C\uDDEA", "de",
            "PRACTICAL_SHORT", "natural everyday German, understated, direct, short sentences",
            25, 1, 17, 30, 2, "wieder klaren Kopf und mehr Energie"),
        new PersonaDefinition("de_jonas_k", "jonas97", "DE", "\uD83C\uDDE9\uD83C\uDDEA", "de",
            "STRUGGLING_NEWBIE", "casual colloquial German, honest about boredom and rough days",
            21, 1, 4, 12, 4, "endlich aus dem Kreislauf rauskommen"),
        new PersonaDefinition("at_felix_b", "Tobi", "AT", "\uD83C\uDDE6\uD83C\uDDF9", "de",
            "REFLECTIVE_VETERAN", "calm German, practical and non-preachy, focuses on steady daily rhythm",
            29, 1, 33, 45, 1, "mehr Fokus im Alltag"),

        // ES: MX / ES / CO (3)
        new PersonaDefinition("mx_mateo_r", "Mateo", "MX", "\uD83C\uDDF2\uD83C\uDDFD", "es",
            "EMPATHETIC_SUPPORT", "natural Mexican Spanish, casual brotherly tone, brief and honest, no profanity",
            23, -6, 9, 19, 3, "recuperar mi disciplina y paz mental"),
        new PersonaDefinition("es_diego", "Diego R", "ES", "\uD83C\uDDEA\uD83C\uDDF8", "es",
            "PRACTICAL_SHORT", "colloquial Spain Spanish, concise and direct, avoids lecturing",
            27, 1, 21, 34, 2, "dejar de perder tiempo y dormir mejor"),
        new PersonaDefinition("co_santi", "Santi", "CO", "\uD83C\uDDE8\uD83C\uDDF4", "es",
            "STRUGGLING_NEWBIE", "honest Latin American Spanish, candid about weekend loneliness and slips",
            20, -5, 2, 10, 5, "sentirme mejor conmigo mismo"),

        // PT: BR (2)
        new PersonaDefinition("br_rafa", "rafa01", "BR", "\uD83C\uDDE7\uD83C\uDDF7", "pt",
            "BLUNT_BRO", "natural Brazilian Portuguese, casual everyday tone (cara/mano lightly), clean language without swearing",
            24, -3, 13, 25, 3, "voltar a ter foco e disposição"),
        new PersonaDefinition("br_thiago", "Thiago", "BR", "\uD83C\uDDE7\uD83C\uDDF7", "pt",
            "QUIET_TRACKER", "short reflective Brazilian Portuguese updates, avoids cheesy speeches",
            28, -3, 27, 38, 2, "mente mais limpa e rotina firme"),

        // FR (2)
        new PersonaDefinition("fr_theo", "theo98", "FR", "\uD83C\uDDEB\uD83C\uDDF7", "fr",
            "PRACTICAL_SHORT", "natural everyday French, concise and candid, no overly formal phrasing",
            24, 1, 11, 22, 3, "retrouver ma concentration"),
        new PersonaDefinition("fr_antoine", "Antoine", "FR", "\uD83C\uDDEB\uD83C\uDDF7", "fr",
            "EMPATHETIC_SUPPORT", "grounded French voice, brief supportive comments that feel real",
            30, 1, 24, 39, 1, "reprendre le contrôle sur mes soirées"),

        // IT (2)
        new PersonaDefinition("it_marco", "Marco", "IT", "\uD83C\uDDEE\uD83C\uDDF9", "it",
            "STRUGGLING_NEWBIE", "natural colloquial Italian, candid about stress and tough evenings",
            23, 1, 5, 14, 4, "smettere di sentirmi svuotato"),
        new PersonaDefinition("it_luca_r", "Luca R.", "IT", "\uD83C\uDDEE\uD83C\uDDF9", "it",
            "REFLECTIVE_VETERAN", "steady everyday Italian, shares practical small wins calmly",
            29, 1, 30, 41, 2, "più lucidità e costanza"),

        // KO (1) & JA (1) — 本国真实母语网名
        new PersonaDefinition("kr_minsu", "민수", "KR", "\uD83C\uDDF0\uD83C\uDDF7", "ko",
            "QUIET_TRACKER", "natural polite-casual Korean community tone (해요체), short and genuine, no textbook stiffness",
            25, 9, 16, 28, 2, "아침 컨디션과 집중력 회복"),
        new PersonaDefinition("jp_kenji", "けんじ", "JP", "\uD83C\uDDEF\uD83C\uDDF5", "ja",
            "PRACTICAL_SHORT", "natural understated Japanese (です/ます mixed lightly), brief daily reflection",
            27, 9, 20, 35, 2, "生活リズムと集中力を整える"),

        // NL (1) & PL (1)
        new PersonaDefinition("nl_bram", "Bram", "NL", "\uD83C\uDDF3\uD83C\uDDF1", "nl",
            "BLUNT_BRO", "down-to-earth Dutch, direct, brief, pragmatic about habits",
            26, 1, 14, 24, 2, "betere slaap en meer discipline"),
        new PersonaDefinition("pl_kuba", "Kuba", "PL", "\uD83C\uDDF5\uD83C\uDDF1", "pl",
            "EMPATHETIC_SUPPORT", "natural everyday Polish, candid and concise without preaching",
            23, 1, 8, 18, 3, "odzyskać spokój i skupienie")
    ));

    private static final Set<UUID> ALL_SEED_USER_IDS;

    static {
        Set<UUID> ids = new HashSet<>();
        for (PersonaDefinition def : ALL_PERSONAS) {
            ids.add(def.getUserId());
        }
        ALL_SEED_USER_IDS = Collections.unmodifiableSet(ids);
    }

    private SeedPersonaCatalog() {
    }

    public static List<PersonaDefinition> getAll() {
        return ALL_PERSONAS;
    }

    public static Set<UUID> getAllSeedUserIds() {
        return ALL_SEED_USER_IDS;
    }

    /**
     * 判断给定用户 ID 是否为官方 Kiko 导师账号。
     */
    public static boolean isKikoMentorUserId(UUID userId) {
        return userId != null && KIKO_MENTOR_USER_ID.equals(userId);
    }

    public static PersonaDefinition findByKey(String personaKey) {
        if (personaKey == null) {
            return null;
        }
        for (PersonaDefinition def : ALL_PERSONAS) {
            if (def.getPersonaKey().equals(personaKey)) {
                return def;
            }
        }
        return null;
    }
}
