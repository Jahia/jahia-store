package org.jahia.modules.forge.security;

import org.jahia.services.content.JCRNodeWrapper;
import org.junit.jupiter.api.Test;

import javax.jcr.RepositoryException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StoreFoldersTest {

    private static final String FOLDER = "/sites/store/companies";

    private static JCRNodeWrapper folder(Map<String, List<String[]>> acl) {
        JCRNodeWrapper folder = mock(JCRNodeWrapper.class);
        when(folder.getPath()).thenReturn(FOLDER);
        when(folder.getAclEntries()).thenReturn(acl);
        return folder;
    }

    private static List<String[]> rows(String[]... rows) {
        return Arrays.asList(rows);
    }

    @Test
    void theTrustedFoldersOfASiteAreTheCompaniesTheCopiesAndTheRecords() {
        assertThat(StoreFolders.paths("store")).containsExactly(FOLDER, "/sites/store/contents/git-store-data",
                "/sites/store/contents/validations");
    }

    @Test
    void eachPrincipalThatHoldsTheRoleFromAboveIsDeniedOnTheFolder() throws RepositoryException {
        Map<String, List<String[]>> acl = new HashMap<>();
        acl.put("u:dev", rows(new String[]{"/sites/store", "GRANT", "store-developer"}));
        acl.put("g:devs", rows(new String[]{"/sites/store/contents", "GRANT", "store-developer"}));
        acl.put("u:admin", rows(new String[]{"/sites/store", "GRANT", "store-administrator"}));
        JCRNodeWrapper folder = folder(acl);

        StoreFolders.lock(folder);

        verify(folder).denyRoles("u:dev", Collections.singleton("store-developer"));
        verify(folder).denyRoles("g:devs", Collections.singleton("store-developer"));
        verify(folder, never()).denyRoles(org.mockito.ArgumentMatchers.eq("u:admin"), any());
    }

    @Test
    void aPrincipalTheFolderAlreadyDeniesIsLeftAlone() throws RepositoryException {
        Map<String, List<String[]>> acl = new HashMap<>();
        acl.put("u:dev", rows(new String[]{"/sites/store", "GRANT", "store-developer"}, new String[]{FOLDER, "DENY", "store-developer"}));
        JCRNodeWrapper folder = folder(acl);

        StoreFolders.lock(folder);

        verify(folder, never()).denyRoles(anyString(), any());
    }

    @Test
    void anAclThatCannotBeReadIsNoGrant() {
        JCRNodeWrapper folder = folder(null);

        assertThatThrownBy(() -> StoreFolders.lock(folder)).isInstanceOf(RepositoryException.class).hasMessageContaining(FOLDER);
    }
}
