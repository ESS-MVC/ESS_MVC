package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.auth.dto.CreateUserDTO;
import com.ess.modules.auth.dto.UpdateUserDTO;
import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.auth.dto.UserStatisticsDTO;
import com.ess.modules.auth.entity.Role;
import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.RoleRepository;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.repository.FacultyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.Duration;
import java.util.regex.Pattern;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.admin.repository.AuditLogRepository;
import com.ess.modules.admin.entity.AuditLog;
import com.ess.modules.constraint.timeblock.ScheduleTimeBlockService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthSessionService authSessions;
    private final FacultyRepository facultyRepository;

    public Page<UserDTO> getAllUsers(String role, String keyword, Pageable pageable) {
        String normalizedRole = normalizeListRole(role);
        String normalizedKeyword = normalizeKeyword(keyword);

        Page<User> users = (normalizedRole == null && normalizedKeyword == null)
                ? userRepository.findAll(pageable)
                : userRepository.searchUsers(normalizedRole, normalizedKeyword, pageable);
        return users.map(this::mapToDTO);
    }

    @Transactional(readOnly = true)
    public Page<UserDTO> getUsersInFaculty(String role, String keyword, String facultyCode, Pageable pageable) {
        String code = facultyCode.trim();
        if (code.isEmpty() || code.length() > 20) {
            throw new BusinessException("Mã khoa không hợp lệ");
        }
        Faculty faculty = facultyRepository.findByCodeIgnoreCase(code)
                .orElseThrow(() -> new BusinessException("Mã khoa không hợp lệ"));
        return userRepository.searchUsersInFaculty(normalizeListRole(role), normalizeKeyword(keyword),
                faculty.getId(), faculty.getName(), pageable).map(this::mapToDTO);
    }

    private static String normalizeListRole(String role) {
        return StringUtils.hasText(role) ? (role.startsWith("ROLE_") ? role : "ROLE_" + role) : null;
    }

    private static String normalizeKeyword(String keyword) {
        return StringUtils.hasText(keyword) ? keyword.trim() : null;
    }

    public UserStatisticsDTO getUserStatistics() {
        return UserStatisticsDTO.builder()
                .totalUsers(userRepository.count())
                .adminCount(userRepository.countByRole_RoleName("ROLE_ADMIN"))
                .officerCount(userRepository.countByRole_RoleName("ROLE_EXAM_OFFICER"))
                .teacherCount(userRepository.countByRole_RoleName("ROLE_TEACHER"))
                .studentCount(userRepository.countByRole_RoleName("ROLE_STUDENT"))
                .lockedCount(userRepository.countByIsLockedTrue())
                .build();
    }

    public UserDTO getUserById(Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));
        return mapToDTO(user);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserDTO createUser(CreateUserDTO dto) {
        PasswordInputPolicy.requireWithinBcryptLimit(dto.getPassword());
        lockIdentifierNamespace();
        String username = dto.getUsername().trim();
        String email = dto.getEmail().trim();
        if (userRepository.existsByUsername(username)) {
            throw new BusinessException("Username '" + username + "' đã tồn tại trong hệ thống");
        }
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException("Email '" + email + "' đã được sử dụng");
        }
        rejectOtherLoginCandidate(username, null);
        rejectOtherLoginCandidate(email, null);

        String targetRole = dto.getRoleName().startsWith("ROLE_") ? dto.getRoleName() : "ROLE_" + dto.getRoleName();
        Role role = roleRepository.findByRoleName(targetRole)
                .orElseThrow(() -> new BusinessException("Vai trò '" + dto.getRoleName() + "' không tồn tại"));

        User user = User.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode(dto.getPassword()))
                .fullName(dto.getFullName().trim())
                .email(email)
                .role(role)
                .isLocked(false)
                .failedAttempts(0)
                .build();

        User saved = userRepository.save(user);
        log.info("Tạo mới thành công người dùng: {} với vai trò {}", saved.getUsername(), targetRole);
        return mapToDTO(saved);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public UserDTO updateUser(Long id, UpdateUserDTO dto) {
        lockIdentifierNamespace();
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));

        String email = dto.getEmail().trim();
        if (!user.getEmail().equalsIgnoreCase(email) && userRepository.existsByEmail(email)) {
            throw new BusinessException("Email '" + email + "' đã được tài khoản khác sử dụng");
        }
        // Do not block unrelated edits to legacy records; an actual email change must be unambiguous.
        if (!Objects.equals(user.getEmail(), email)) {
            rejectOtherLoginCandidate(email, id);
        }

        user.setFullName(dto.getFullName().trim());
        user.setEmail(email);

        boolean revokeSessions = false;
        if (StringUtils.hasText(dto.getRoleName())) {
            String roleName = dto.getRoleName().startsWith("ROLE_") ? dto.getRoleName() : "ROLE_" + dto.getRoleName();
            Role role = roleRepository.findByRoleName(roleName)
                    .orElseThrow(() -> new BusinessException("Vai trò '" + dto.getRoleName() + "' không tồn tại"));
            revokeSessions = user.getRole() == null || !Objects.equals(user.getRole().getRoleName(), role.getRoleName());
            user.setRole(role);
        }

        if (dto.getIsLocked() != null) {
            revokeSessions |= dto.getIsLocked() || user.isLocked() != dto.getIsLocked();
            user.setLocked(dto.getIsLocked());
            user.setLockedUntil(null);
            if (!dto.getIsLocked()) {
                user.setFailedAttempts(0);
            }
        }

        User updated = userRepository.save(user);
        if (revokeSessions) {
            authSessions.revokeForUser(id);
        }
        return mapToDTO(updated);
    }

    @Transactional
    public void resetPassword(Long id, String newPassword) {
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));

        if (!StringUtils.hasText(newPassword) || newPassword.length() < 6) {
            throw new BusinessException(400, "Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        PasswordInputPolicy.requireWithinBcryptLimit(newPassword);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setFailedAttempts(0);
        user.setLocked(false);
        user.setLockedUntil(null);

        userRepository.save(user);
        authSessions.revokeForUser(id);
        log.info("Đã reset mật khẩu thành công cho tài khoản ID: {}", id);
    }

    @Transactional
    public void lockOrUnlockUser(Long id, boolean isLocked) {
        User user = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng với ID: " + id));
        user.setLocked(isLocked);
        user.setLockedUntil(null);
        if (!isLocked) {
            user.setFailedAttempts(0);
        }
        userRepository.save(user);
        authSessions.revokeForUser(id);
    }

    /**
     * A shared DB row lock, not a JVM mutex. Acquire before user reads/write locks;
     * READ_COMMITTED observes previous account mutations after a waiter acquires it.
     * Catalog account creation also participates; authentication keeps failing
     * closed for any legacy/external cross-field ambiguity.
     */
    private void lockIdentifierNamespace() {
        roleRepository.lockAccountIdentifierNamespace().orElseThrow(() ->
                new BusinessException(503, "Không thể xác nhận cấu hình vai trò quản trị."));
    }

    /** Apply the same case/collation-aware identifier comparison used during authentication. */
    private void rejectOtherLoginCandidate(String identifier, Long currentUserId) {
        boolean usedByAnother = userRepository.findLoginCandidates(identifier).stream()
                .anyMatch(candidate -> currentUserId == null || !Objects.equals(currentUserId, candidate.getId()));
        if (usedByAnother) {
            throw new BusinessException(409, "Tên đăng nhập hoặc email trùng với tài khoản khác.");
        }
    }

    private UserDTO mapToDTO(User user) {
        return UserDTO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .fullName(user.getFullName())
                .email(user.getEmail())
                .role(user.getRole() != null ? user.getRole().getRoleName() : null)
                .isLocked(user.isLocked())
                .failedAttempts(user.getFailedAttempts())
                .lockedUntil(user.getLockedUntil())
                .build();
    }

    record ProductionSettings(String username, String email, String fullName, String passwordFile,
                              boolean provision, boolean attested, String jdbcUrl) {}
    record MigrationWitness(String version, String script, Integer checksum, String type, boolean success) {}
    record SeedWitness(Set<String> identifiers, Set<String> fingerprints) {}

    static final class ProductionRelease {
        private static final String V2 = "V2__seed_exam_scheduling_data.sql";
        private static final String V3 = "V3__seed_qnu_curriculum_and_students.sql";
        private static final Pattern SEED_ROW = Pattern.compile(
                "(?m)^\\h*\\((?:[0-9]+,\\h*)?'([^'\\r\\n]+)',\\h*'(\\$2[aby]\\$[0-9]{2}\\$[./A-Za-z0-9]{53})',"
                        + "\\h*'(?:''|[^'\\r\\n])*',\\h*'([^'\\r\\n]+)',\\h*[0-9]+\\),?\\h*$");
        private ProductionRelease() {}
        private static final class ImmutableRelease {
            static final Map<Integer, MigrationWitness> migrations = loadMigrations();
            static final SeedWitness seeds = loadSeeds();
        }
        static Map<Integer, MigrationWitness> migrations() { return ImmutableRelease.migrations; }
        static SeedWitness seeds() { return ImmutableRelease.seeds; }

        static String normalizeIdentity(String identity) {
            return identity == null ? "" : java.text.Normalizer.normalize(
                    identity.trim().toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFKD)
                    .replaceAll("\\p{M}+", "");
        }
        static String fingerprint(String encoded) {
            if (encoded == null) return "";
            try {
                return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(encoded.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException ex) {
                throw productionFailure("Required production credential fingerprint algorithm is unavailable.");
            }
        }
        static boolean seedCredential(User user) {
            return seeds().fingerprints().contains(fingerprint(user.getPasswordHash()));
        }
        static boolean seedIdentity(String identity) {
            return seeds().identifiers().contains(normalizeIdentity(identity));
        }
        static boolean blocksAuthentication(User user) {
            return user.getPasswordHash() == null || seedCredential(user)
                    || seedIdentity(user.getUsername()) || seedIdentity(user.getEmail());
        }
        /** Java denial is only a conservative shortcut; SQL collation is authoritative for eligibility. */
        static boolean eligibleAccount(UserRepository users, User user) {
            if (user.getId()==null || blocksAuthentication(user)) return false;
            SeedWitness policy=seeds();
            return users.countProductionEligibleAccountById(user.getId(),policy.fingerprints(),policy.identifiers())==1;
        }
        private static String releaseText(org.springframework.core.io.Resource resource) {
            try (var in = resource.getInputStream()) {
                return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            } catch (java.io.IOException ex) {
                throw productionFailure("Packaged production migration inventory is unavailable.");
            }
        }
        // Flyway 10.10.0 ChecksumCalculator: CRC32 UTF-8 logical lines, no newline;
        // strip BOM from first line only. Preserve signed int.
        static int sqlChecksum(String sql) {
            var crc = new java.util.zip.CRC32();
            try (var reader = new java.io.BufferedReader(new java.io.StringReader(sql))) {
                String line = reader.readLine();
                if (line != null && line.startsWith("\uFEFF")) line = line.substring(1);
                while (line != null) {
                    crc.update(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    line = reader.readLine();
                }
            } catch (java.io.IOException impossible) {
                throw productionFailure("Cannot verify packaged migration checksum.");
            }
            return (int) crc.getValue();
        }
        private static Map<Integer, MigrationWitness> loadMigrations() {
            try {
                var resources = new org.springframework.core.io.support.PathMatchingResourcePatternResolver(
                        UserService.class.getClassLoader()).getResources("classpath*:db/migration/V*__*.sql");
                var inventory = new TreeMap<Integer, MigrationWitness>();
                for (var resource : resources) {
                    String name = resource.getFilename();
                    var matcher = Pattern.compile("V([1-9][0-9]*)__.+\\.sql").matcher(name == null ? "" : name);
                    if (!matcher.matches()) throw productionFailure("Unexpected production migration filename.");
                    int version = Integer.parseInt(matcher.group(1));
                    if (inventory.putIfAbsent(version, new MigrationWitness(Integer.toString(version), name,
                            sqlChecksum(releaseText(resource)), "SQL", true)) != null)
                        throw productionFailure("Duplicate packaged production migration version.");
                }
                var expected = new TreeSet<Integer>();
                for (int i=1; i<=33; i++) if (i!=9) expected.add(i);
                if (!inventory.keySet().equals(expected))
                    throw productionFailure("Production release must contain the exact 32 approved V33 migrations.");
                return Collections.unmodifiableMap(inventory);
            } catch (java.io.IOException ex) {
                throw productionFailure("Cannot enumerate the packaged production migration inventory.");
            }
        }
        private static SeedWitness loadSeeds() {
            Set<String> identifiers = new TreeSet<>(), fingerprints = new TreeSet<>();
            for (String file : List.of(V2,V3)) {
                String sql = releaseText(new org.springframework.core.io.ClassPathResource("db/migration/"+file));
                int start = sql.indexOf("INSERT INTO " + (char)96 + "users" + (char)96), end = sql.indexOf(';',start);
                if (start<0 || end<0) throw productionFailure("Cannot verify immutable demo account manifest.");
                var matcher = SEED_ROW.matcher(sql.substring(start,end));
                int count=0;
                while (matcher.find()) {
                    if (!identifiers.add(normalizeIdentity(matcher.group(1))) ||
                            !identifiers.add(normalizeIdentity(matcher.group(3))))
                        throw productionFailure("Duplicated identifiers in immutable demo account manifest.");
                    fingerprints.add(fingerprint(matcher.group(2)));
                    count++;
                }
                if (count != (V2.equals(file)?4:50))
                    throw productionFailure("Unexpected immutable demo account manifest cardinality.");
            }
            if (identifiers.size()!=108 || fingerprints.isEmpty())
                throw productionFailure("Immutable demo account manifest is incomplete.");
            return new SeedWitness(Set.copyOf(identifiers), Set.copyOf(fingerprints));
        }
        static void requireLedger(List<MigrationWitness> actual) {
            if (!new ArrayList<>(migrations().values()).equals(actual))
                throw productionFailure("Production Flyway ledger does not match the packaged V33 release.");
        }
        static int expectedDbPort(String url) {
            var matcher = Pattern.compile("jdbc:mysql://127\\.0\\.0\\.1:([1-9][0-9]{0,4})/ess_mvc_prod\\?sslMode=VERIFY_IDENTITY&tlsVersions=TLSv1\\.3&serverTimezone=Asia/Ho_Chi_Minh&characterEncoding=UTF-8")
                    .matcher(url == null ? "" : url);
            if (!matcher.matches()) throw productionFailure("Production JDBC contract is invalid.");
            int port = Integer.parseInt(matcher.group(1));
            if (port>65535) throw productionFailure("Production database port is invalid.");
            return port;
        }
        static void validateDatabase(java.sql.Connection connection, String jdbcUrl) throws java.sql.SQLException {
            final int port = expectedDbPort(jdbcUrl);
            if (!jdbcUrl.equals(connection.getMetaData().getURL()))
                throw productionFailure("Production JDBC endpoint does not match the pinned deployment.");
            try (var statement = connection.createStatement()) {
                try (var rs = statement.executeQuery("SELECT DATABASE(), CURRENT_USER(), @@port")) {
                    if (!rs.next() || !"ess_mvc_prod".equals(rs.getString(1))
                            || !Set.of("ess_mvc_prod@localhost","ess_mvc_prod@127.0.0.1").contains(rs.getString(2))
                            || rs.getInt(3)!=port || rs.next())
                        throw productionFailure("Production database identity is inconsistent.");
                }
                try (var rs = statement.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_version'")) {
                    if (!rs.next() || !"TLSv1.3".equals(rs.getString(2)) || rs.next())
                        throw productionFailure("Production database session must use verified TLS 1.3.");
                }
                var rows = new ArrayList<MigrationWitness>();
                try (var rs = statement.executeQuery(
                        "SELECT version, script, checksum, type, success FROM flyway_schema_history ORDER BY installed_rank")) {
                    while (rs.next()) {
                        String version=rs.getString(1), script=rs.getString(2);
                        int checksum=rs.getInt(3);
                        Integer recorded=rs.wasNull()?null:checksum;
                        rows.add(new MigrationWitness(version,script,recorded,rs.getString(4),rs.getBoolean(5)));
                    }
                }
                requireLedger(rows);
            }
        }
    }

    private static IllegalStateException productionFailure(String message) {
        return new IllegalStateException(message);
    }

    /** Eager; executes through the transactional UserService proxy before incoming HTTP. */
    @org.springframework.stereotype.Component
    @org.springframework.context.annotation.Profile("production")
    @Lazy(false)
    @RequiredArgsConstructor
    public static class ProductionAccountStartup implements org.springframework.beans.factory.SmartInitializingSingleton {
        private final UserService service;
        private final org.springframework.core.env.Environment environment;
        // Production-only bean; no persistence dependency is injected into QA/web slice UserService beans.
        @jakarta.persistence.PersistenceContext
        private jakarta.persistence.EntityManager productionEntityManager;

        /** Same immutable seed-identity policy used by startup and authentication. */
        public static boolean isReservedIdentifier(String identifier) {
            return ProductionRelease.seedIdentity(identifier);
        }

        @Override public void afterSingletonsInstantiated() {
            try {
                service.prepareProductionAccounts(new ProductionSettings(
                        environment.getProperty("app.mvc.bootstrap.admin-username"),
                        environment.getProperty("app.mvc.bootstrap.admin-email"),
                        environment.getProperty("app.mvc.bootstrap.admin-full-name"),
                        environment.getProperty("app.mvc.bootstrap.password-file"),
                        environment.getProperty("app.mvc.bootstrap.provision-initial-admin",Boolean.class,false),
                        environment.getProperty("app.mvc.bootstrap.seed-provenance-attested",Boolean.class,false),
                        environment.getProperty("spring.datasource.url")),productionEntityManager);
            } catch (RuntimeException ex) {
                // Do not attach arbitrary SQL/config/encoding exception details to boot logs.
                throw productionFailure("Production account preparation failed; verify deployment identity, ledger, seed provenance and named administrator.");
            }
        }
    }

    /** Verify storage before mutation; seed retirement and initial named admin are one atomic transaction. */
    @Transactional(isolation=Isolation.READ_COMMITTED, rollbackFor=Exception.class)
    public void prepareProductionAccounts(ProductionSettings settings,
                                          jakarta.persistence.EntityManager productionEntityManager) {
        if (productionEntityManager==null)
            throw productionFailure("Production transaction persistence context is unavailable.");
        if (!settings.attested() || settings.username()==null
                || !settings.username().matches("[a-zA-Z][a-zA-Z0-9._-]{2,49}")
                || ProductionRelease.seedIdentity(settings.username()))
            throw productionFailure("Production seed provenance and distinct named administrator are required.");
        productionEntityManager.unwrap(org.hibernate.Session.class)
                .doWork(connection -> ProductionRelease.validateDatabase(connection,settings.jdbcUrl()));
        lockIdentifierNamespace();
        var policy = ProductionRelease.seeds();
        var seedIds = new TreeSet<>(userRepository.findProductionSeedCandidateIds(
                policy.fingerprints(),policy.identifiers()));
        var retire = new ArrayList<User>();
        long seedAdmins=0;
        for (Long id:seedIds) {
            User u=userRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> productionFailure("Production seed account changed during preparation."));
            if (u.getRole()!=null && "ROLE_ADMIN".equals(u.getRole().getRoleName())) seedAdmins++;
            if (ProductionRelease.seedCredential(u)) retire.add(u);
            // DB collation selected this namespace. A changed active credential could be official.
            else if (!u.isLocked() || u.getLockedUntil()!=null)
                throw productionFailure("Active reserved seed identity has changed credentials; reconcile it offline.");
        }

        var matches = userRepository.findLoginCandidates(settings.username());
        User namedAdmin;
        if (matches.size()>1) throw productionFailure("Named production administrator is ambiguous.");
        if (!matches.isEmpty()) {
            namedAdmin=userRepository.findByIdForUpdate(matches.getFirst().getId())
                    .orElseThrow(() -> productionFailure("Named production administrator changed during preparation."));
            if (!settings.username().equals(namedAdmin.getUsername()) || namedAdmin.isLocked()
                    || namedAdmin.getLockedUntil()!=null || seedIds.contains(namedAdmin.getId())
                    || !ProductionRelease.eligibleAccount(userRepository,namedAdmin) || namedAdmin.getRole()==null
                    || !"ROLE_ADMIN".equals(namedAdmin.getRole().getRoleName()))
                throw productionFailure("Existing named production administrator is not eligible.");
            // Existing account is never reset, even if the provision flag/file was retained.
        } else {
            if (!settings.provision() || userRepository.countByRole_RoleName("ROLE_ADMIN")!=seedAdmins)
                throw productionFailure("Initial administrator provisioning requires explicit authorization and no other non-seed administrator.");
            String email=settings.email(), name=settings.fullName();
            if (email==null || !BulkAccountImport.validEmail(email) || ProductionRelease.seedIdentity(email)
                    || name==null || name.isBlank() || !name.equals(name.trim()) || name.length()>150)
                throw productionFailure("Distinct initial administrator email and full name are required.");
            UserRepository.checkNewIdentifiers(userRepository,List.of(settings.username(),email));
            Role role=roleRepository.findByRoleName("ROLE_ADMIN")
                    .orElseThrow(() -> productionFailure("Production ADMIN role is missing."));
            char[] password=readProvisionSecret(settings.passwordFile());
            try {
                namedAdmin=User.builder().username(settings.username()).email(email).fullName(name).role(role)
                        .passwordHash(passwordEncoder.encode(java.nio.CharBuffer.wrap(password)))
                        .isLocked(false).failedAttempts(0).build();
            } finally { Arrays.fill(password,'\0'); }
            userRepository.saveAndFlush(namedAdmin);
            UserRepository.checkPersistedCrossColumnIdentifiers(userRepository,List.of(settings.username(),email));
            if (!ProductionRelease.eligibleAccount(userRepository,namedAdmin))
                throw productionFailure("Initial administrator conflicts with the reserved production namespace.");
        }
        var random=new SecureRandom();
        for (User u:retire) {
            byte[] entropy=new byte[32];
            random.nextBytes(entropy);
            try { u.setPasswordHash(passwordEncoder.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(entropy))); }
            finally { Arrays.fill(entropy,(byte)0); }
            u.setLocked(true); u.setLockedUntil(null); u.setFailedAttempts(0);
            userRepository.save(u);
            authSessions.revokeForUser(u.getId());
        }
        userRepository.flush();
        log.info("Production account preparation completed; retired {} original demo credentials.",retire.size());
    }

    /** Protected file mount only; do not read a file on restart with an eligible existing administrator. */
    private static char[] readProvisionSecret(String file) {
        try {
            if (file==null) throw productionFailure("Initial administrator secret file is required.");
            var path=java.nio.file.Path.of(file);
            // Check both canonical resolutions; never traverse a link/junction or a dot segment,
            // and also reject a final symlink when opening the protected one-time file.
            if (!path.isAbsolute() || !path.equals(path.normalize())
                    || !path.equals(path.toRealPath())
                    || !path.equals(path.toRealPath(java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    || !java.nio.file.Files.isRegularFile(path,java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || java.nio.file.Files.size(path)>74)
                throw productionFailure("Initial administrator secret file is invalid.");
            byte[] bytes;
            try (var in=java.nio.file.Files.newInputStream(path,java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                bytes=in.readNBytes(75);
            }
            try {
                int n=bytes.length;
                if (n>0 && bytes[n-1]=='\n') { n--; if(n>0 && bytes[n-1]=='\r') n--; }
                if(n<32 || n>64) throw productionFailure("Initial administrator secret must be a random 32-64 character base64url string.");
                char[] result=new char[n];
                for (int i=0;i<n;i++) {
                    int c=Byte.toUnsignedInt(bytes[i]);
                    if (!(c>='A'&&c<='Z' || c>='a'&&c<='z' || c>='0'&&c<='9' || c=='_' || c=='-')) {
                        Arrays.fill(result,'\0');
                        throw productionFailure("Invalid initial administrator secret format.");
                    }
                    result[i]=(char)c;
                }
                return result;
            } finally { Arrays.fill(bytes,(byte)0); }
        } catch (java.io.IOException | java.nio.file.InvalidPathException ex) {
            throw productionFailure("Initial administrator secret file cannot be read safely.");
        }
    }

    /** Separate native MVC import command: no caller-supplied role, password or user ID. */
    @Service
    @RequiredArgsConstructor
    @PreAuthorize("hasRole('ADMIN')")
    public static class BulkAccountImport {
        public static final int MAX_ROWS = 1000;
        private final UserRepository users;
        private final RoleRepository roles;
        private final StudentRepository students;
        private final InvigilatorRepository lecturers;
        private final AuditLogRepository audit;
        private final PasswordEncoder encoder;
        @Autowired @Lazy private ScheduleTimeBlockService schedulingGate;
        private final SecureRandom random = new SecureRandom();
        private static final Pattern CODE = Pattern.compile("[A-Z0-9._-]{1,50}");
        private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:[.][A-Za-z0-9-]+)+");

        public enum Kind { GIANG_VIEN, SINH_VIEN }
        public record Row(Kind kind, int line, String code, String email) {}
        public record Review(Row row, String name, String state, String reason) {}
        public record Preview(List<Review> items) {
            public Preview { items = List.copyOf(items); }
            public boolean clean() { return !items.isEmpty() && items.stream().noneMatch(r -> r.state().equals("ERROR")); }
        }
        public record Ticket(String token, Preview preview) {}
        private record Draft(String session, String actor, Instant expiry, List<Row> rows, Preview preview) {}
        private final Map<String,Draft> drafts = new HashMap<>();

        @Transactional(readOnly = true)
        public Ticket preview(String session, String actor, List<Row> rows) {
            if (rows.isEmpty() || rows.size()>MAX_ROWS) throw invalid("Tệp phải có từ 1 đến 1000 dòng tài khoản.");
            var preview = inspect(rows);
            synchronized (drafts) {
                drafts.values().removeIf(d -> !d.expiry().isAfter(Instant.now()) ||
                        (d.session().equals(session) && d.actor().equals(actor)));
                if (drafts.size()>=8) throw invalid("Bộ nhớ bản xem trước đang đầy.");
                String token=UUID.randomUUID().toString();
                drafts.put(token,new Draft(session,actor,Instant.now().plus(Duration.ofMinutes(15)),List.copyOf(rows),preview));
                return new Ticket(token,preview);
            }
        }

        private static BusinessException invalid(String message) { return new BusinessException(400,message); }
        private Draft take(String session, String actor, String token) {
            synchronized (drafts) {
                Draft d=drafts.get(token);
                if(d==null || !d.expiry().isAfter(Instant.now()) || !d.session().equals(session) || !d.actor().equals(actor))
                    throw invalid("Bản xem trước không hợp lệ hoặc đã hết hạn.");
                drafts.remove(token); // one-use token, including a failed or stale apply
                return d;
            }
        }

        public void discard(String session, String actor, String token) { take(session,actor,token); }

        @Transactional(isolation=Isolation.READ_COMMITTED, rollbackFor=Exception.class)
        public int apply(String session, String actor, String token, String ip) {
            Draft d=take(session,actor,token);
            // Same order as catalog data writers: scheduling gate, namespace, user rows.
            schedulingGate.lockForMutation();
            roles.lockAccountIdentifierNamespace().orElseThrow(() -> new BusinessException(503,"Không xác nhận được khóa định danh."));
            Preview current=inspect(d.rows());
            if(!current.clean() || !current.equals(d.preview())) throw new BusinessException(409,"Dữ liệu đã thay đổi hoặc còn lỗi. Hãy tải lại và kiểm tra.");
            User admin=users.findByUsername(actor).flatMap(u -> users.findByIdForUpdate(u.getId()))
                    .filter(u -> u.getRole()!=null && "ROLE_ADMIN".equals(u.getRole().getRoleName()) && !u.isLocked())
                    .orElseThrow(() -> new org.springframework.security.access.AccessDeniedException("Chỉ Admin hoạt động được nhập tài khoản."));
            List<User> created=new ArrayList<>();
            for (Review r:current.items()) {
                if(!r.state().equals("NEW_LOCKED")) continue;
                Role role=roles.findByRoleName(role(r.row())).orElseThrow(() -> new BusinessException(503,"Thiếu vai trò tài khoản."));
                byte[] secret=new byte[32];
                random.nextBytes(secret);
                String hash=encoder.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(secret));
                Arrays.fill(secret,(byte)0);
                created.add(User.builder().username(r.row().code()).email(r.row().email()).fullName(r.name())
                        .role(role).passwordHash(hash).isLocked(true).failedAttempts(0).build());
            }
            users.saveAllAndFlush(created);
            audit.save(AuditLog.builder().userId(admin.getId()).action("IMPORT_ACCOUNTS")
                    .targetEntity("UserBatch").afterStateJson("{\"created\":"+created.size()+",\"unchanged\":"+(current.items().size()-created.size())+"}")
                    .ipAddress(ip==null?null:ip.substring(0,Math.min(ip.length(),50))).build());
            users.flush(); // also flushes the appended audit before transaction commit
            return created.size();
        }

        private static String role(Row row) { return row.kind()==Kind.GIANG_VIEN?"ROLE_TEACHER":"ROLE_STUDENT"; }
        private static boolean validEmail(String email) {
            if (email.length()>150 || !EMAIL.matcher(email).matches() || email.contains("..")) return false;
            String[] parts=email.split("@",-1);
            if(parts.length!=2 || parts[0].length()>64 || parts[0].startsWith(".") || parts[0].endsWith("."))return false;
            for(String label:parts[1].split("[.]"))if(label.length()>63 || label.startsWith("-") || label.endsWith("-"))return false;
            return true;
        }
        private Preview inspect(List<Row> rows) {
            Map<String,Integer> counts=new HashMap<>();
            for(Row row:rows) {
                counts.merge(row.code().toLowerCase(Locale.ROOT),1,Integer::sum);
                counts.merge(row.email().toLowerCase(Locale.ROOT),1,Integer::sum);
            }
            List<Review> out=new ArrayList<>();
            for(Row row:rows) {
                if(!CODE.matcher(row.code()).matches() || !validEmail(row.email())) { out.add(error(row,"Mã hoặc email không hợp lệ")); continue; }
                if(counts.get(row.code().toLowerCase(Locale.ROOT))>1 || counts.get(row.email().toLowerCase(Locale.ROOT))>1) {
                    out.add(error(row,"Trùng định danh trong tệp")); continue;
                }
                var teacher=lecturers.findByTeacherCode(row.code());
                var student=students.findByStudentCode(row.code());
                String name;
                if(row.kind()==Kind.GIANG_VIEN) {
                    if(teacher.isEmpty() || student.isPresent() || !teacher.get().isActive() ||
                            !row.code().equals(teacher.get().getTeacherCode()) || teacher.get().getEmail()==null ||
                            !row.email().equalsIgnoreCase(teacher.get().getEmail())) {
                        out.add(error(row,"Không khớp giảng viên hoạt động, mã hoặc email danh mục")); continue;
                    }
                    name=teacher.get().getFullName();
                } else {
                    if(student.isEmpty() || teacher.isPresent() || !row.code().equals(student.get().getStudentCode())) {
                        out.add(error(row,"Không khớp duy nhất một sinh viên trong danh mục")); continue;
                    }
                    name=student.get().getFullName();
                }
                if(name==null || name.isBlank() || name.length()>150) {
                    out.add(error(row,"Họ tên danh mục không hợp lệ")); continue;
                }
                var byCode=users.findLoginCandidates(row.code());
                var byEmail=users.findLoginCandidates(row.email());
                if(byCode.isEmpty() && byEmail.isEmpty()) out.add(new Review(row,name,"NEW_LOCKED","Tạo mới và khóa"));
                else if(byCode.size()==1 && byEmail.size()==1 && Objects.equals(byCode.getFirst().getId(),byEmail.getFirst().getId())) {
                    User u=byCode.getFirst();
                    if(row.code().equals(u.getUsername()) && row.email().equalsIgnoreCase(u.getEmail()) &&
                            u.getRole()!=null && role(row).equals(u.getRole().getRoleName()) && name.equals(u.getFullName()))
                        out.add(new Review(row,name,"EXISTING_UNCHANGED","Giữ nguyên tài khoản, mật khẩu và phiên"));
                    else out.add(error(row,"Tài khoản đã có nhưng không trùng khớp hồ sơ"));
                } else out.add(error(row,"Tên đăng nhập hoặc email đang xung đột"));
            }
            return new Preview(out);
        }
        private static Review error(Row row,String reason) { return new Review(row,"","ERROR",reason); }
    }

}

