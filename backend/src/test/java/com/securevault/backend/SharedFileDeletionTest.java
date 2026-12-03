package com.securevault.backend;

import com.securevault.backend.entities.Folder;
import com.securevault.backend.entities.SharedFile;
import com.securevault.backend.entities.StoredFile;
import com.securevault.backend.entities.User;
import com.securevault.backend.repositories.FolderRepository;
import com.securevault.backend.repositories.SharedFileRepository;
import com.securevault.backend.repositories.StoredFileRepository;
import com.securevault.backend.repositories.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// A file shared with another user is still its owner's to delete, on its own
// or together with the folder that holds it. The share goes with it.
@SpringBootTest
@AutoConfigureMockMvc
class SharedFileDeletionTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired StoredFileRepository files;
    @Autowired SharedFileRepository shares;
    @Autowired FolderRepository folders;

    @Value("${app.storage.path}") String storagePath;

    private User alice;
    private User bob;

    @BeforeEach
    void setUp() {
        clean();
        alice = newUser("alice");
        bob = newUser("bob");
    }

    // the other test classes share this database and do not know about folders
    @AfterEach
    void clean() {
        shares.deleteAll();
        files.deleteAll();
        List<Folder> all = folders.findAll();
        all.forEach(f -> f.setParentFolder(null));
        folders.saveAll(all);
        folders.deleteAll();
        users.deleteAll();
    }

    @Test
    void ownerCanDeleteAFileSharedWithSomeoneElse() throws Exception {
        StoredFile file = newFile(alice, null);
        share(file);

        mvc.perform(delete("/api/files/" + file.getId()).with(user("alice")))
           .andExpect(status().isNoContent());

        assertTrue(files.findById(file.getId()).isEmpty());
        assertEquals(0, shares.count());
        assertFalse(Files.exists(blob(file)));
        mvc.perform(get("/api/files/shared").with(user("bob")))
           .andExpect(status().isOk())
           .andExpect(content().json("[]"));
    }

    @Test
    void ownerCanDeleteAFolderHoldingASharedFile() throws Exception {
        Folder top = newFolder(alice, null);
        Folder nested = newFolder(alice, top);
        StoredFile file = newFile(alice, nested);
        share(file);

        mvc.perform(delete("/api/folders/" + top.getId()).with(user("alice")))
           .andExpect(status().isNoContent());

        assertEquals(0, folders.count());
        assertEquals(0, files.count());
        assertEquals(0, shares.count());
        assertFalse(Files.exists(blob(file)));
    }

    @Test
    void deletingOneSharedFileLeavesOtherSharesAlone() throws Exception {
        StoredFile gone = newFile(alice, null);
        StoredFile kept = newFile(alice, null);
        share(gone);
        share(kept);

        mvc.perform(delete("/api/files/" + gone.getId()).with(user("alice")))
           .andExpect(status().isNoContent());

        assertEquals(1, shares.count());
        assertTrue(shares.findByFileAndReceiver(kept, bob).isPresent());
        assertTrue(Files.exists(blob(kept)));
    }

    @Test
    void theRecipientCannotDeleteTheOwnersFile() throws Exception {
        StoredFile file = newFile(alice, null);
        share(file);

        mvc.perform(delete("/api/files/" + file.getId()).with(user("bob")))
           .andExpect(status().isForbidden());

        assertTrue(files.findById(file.getId()).isPresent());
        assertEquals(1, shares.count());
        assertTrue(Files.exists(blob(file)));
    }

    private User newUser(String name) {
        User u = new User();
        u.setUsername(name);
        u.setEmail(name + "@example.test");
        u.setPassword("irrelevant-for-these-tests");
        u.setEnabled(true);
        return users.save(u);
    }

    private Folder newFolder(User owner, Folder parent) {
        Folder f = new Folder();
        f.setUser(owner);
        f.setEncName("enc-folder");
        f.setIv("iv");
        f.setParentFolder(parent);
        return folders.save(f);
    }

    private StoredFile newFile(User owner, Folder folder) throws Exception {
        String physical = UUID.randomUUID().toString();
        Path dir = Path.of(storagePath).toAbsolutePath().normalize();
        Files.createDirectories(dir);
        Files.write(dir.resolve(physical), "ciphertext".getBytes());

        StoredFile f = new StoredFile();
        f.setUser(owner);
        f.setFolder(folder);
        f.setEncName("enc-name");
        f.setIv("iv");
        f.setWrappedDek("wrapped");
        f.setDekIv("dek-iv");
        f.setStoragePath(physical);
        f.setFileSize(10L);
        return files.save(f);
    }

    private void share(StoredFile file) {
        SharedFile s = new SharedFile();
        s.setFile(file);
        s.setSender(alice);
        s.setReceiver(bob);
        s.setDek("dek-wrapped-for-bob");
        shares.save(s);
    }

    private Path blob(StoredFile file) {
        return Path.of(storagePath).toAbsolutePath().normalize().resolve(file.getStoragePath());
    }
}
