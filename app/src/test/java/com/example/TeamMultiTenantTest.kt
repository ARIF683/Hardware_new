package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.auth.AuthManager
import com.example.data.local.AppDatabase
import com.example.data.model.Item
import com.example.data.remote.RemoteStoreProfile
import com.example.data.remote.StoreProfileSyncCodec
import com.example.data.remote.SupabaseClient
import com.example.ui.StockViewModel
import com.example.ui.screens.TeamGateScreen
import com.example.ui.theme.StockManagerTheme
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TeamMultiTenantTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences("stock_manager_auth", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        app.getSharedPreferences("store_profile_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            AppDatabase.getDatabase(app).clearAllTables()
        }
    }

    @Test
    fun `invite code formatting and deep link parser work for codes and join uris`() {
        assertEquals("HSA1B2C3", AuthManager.normalizeInviteCode(" hs-a1b2 c3 "))
        assertEquals("HS-A1B2C3", AuthManager.formatInviteCode("hs a1b2c3"))
        assertEquals("CUSTOM99", AuthManager.formatInviteCode("custom-99"))
        assertEquals(
            "hardwarestock://join?code=HS-A1B2C3",
            AuthManager.buildJoinLink("hsa1b2c3")
        )

        val validUri = Uri.parse("hardwarestock://join?code=hs-x9y8z7")
        val pathUri = Uri.parse("hardwarestock://join/hs123456")
        val unrelatedUri = Uri.parse("hardwarestock://auth-callback?code=hs-x9y8z7")
        val shortUri = Uri.parse("hardwarestock://join?code=ab")

        assertTrue(AuthManager.isTeamJoinDeepLink(validUri))
        assertEquals("HS-X9Y8Z7", AuthManager.extractJoinCode(validUri))
        assertEquals("HS-123456", AuthManager.extractJoinCode(pathUri))
        assertFalse(AuthManager.isTeamJoinDeepLink(unrelatedUri))
        assertNull(AuthManager.extractJoinCode(unrelatedUri))
        assertNull(AuthManager.extractJoinCode(shortUri))
    }

    @Test
    fun `store profile codec isolates row id and team_id per team`() {
        assertEquals(
            StoreProfileSyncCodec.PROFILE_CLIENT_ID,
            StoreProfileSyncCodec.profileIdForTeam(null)
        )
        assertEquals(
            StoreProfileSyncCodec.PROFILE_CLIENT_ID,
            StoreProfileSyncCodec.profileIdForTeam("")
        )
        assertEquals(
            StoreProfileSyncCodec.PROFILE_CLIENT_ID,
            StoreProfileSyncCodec.profileIdForTeam(AuthManager.DEFAULT_LEGACY_TEAM_ID)
        )
        assertEquals(
            "profile_team_abc",
            StoreProfileSyncCodec.profileIdForTeam("team_abc")
        )

        val payload = StoreProfileSyncCodec.toStoreProfilePayload(
            profile = RemoteStoreProfile(storeName = "Ambika Hardware", updatedAt = 12345L),
            updatedBy = "Owner@Shop.com",
            teamId = "team_abc"
        )
        assertEquals("profile_team_abc", payload.getString("id"))
        assertEquals("team_abc", payload.getString("team_id"))
        assertEquals("owner@shop.com", payload.getString("updated_by"))
    }

    @Test
    fun `supabase client injects active team filter and team_id payload across operations`() = runTest {
        data class CapturedCall(val method: String, val url: String, val body: String)
        val capturedCalls = CopyOnWriteArrayList<CapturedCall>()
        var currentTeamId: String? = "team_alpha"

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            val bodyStr = buf.readUtf8()
            val urlStr = req.url.toString()
            capturedCalls.add(CapturedCall(req.method, urlStr, bodyStr))

            val respBody = when {
                req.method == "GET" && urlStr.contains("/rest/v1/store_profile") -> {
                    """[{"id":"profile_${currentTeamId}","profile_json":"{\"storeName\":\"Shop $currentTeamId\",\"updatedAt\":999}"}]"""
                }
                req.method == "GET" -> "[]"
                else -> ""
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(if (req.method == "POST") 201 else 200)
                .message("OK")
                .body(respBody.toResponseBody("application/json".toMediaType()))
                .build()
        }

        val okHttp = OkHttpClient.Builder().addInterceptor(interceptor).build()
        val client = SupabaseClient(
            baseUrl = "https://mock.supabase.co",
            apiKey = "anon-key",
            okHttpClient = okHttp
        ).apply {
            configureAuth(accessTokenProvider = { "jwt-token" })
            configureTeamProvider { currentTeamId }
        }

        // Team Alpha queries and writes
        client.fetchAllItems()
        val profileAlpha = client.fetchStoreProfile()
        client.upsertItems(listOf(Item(id = "i-1", o = 1, name = "PVC Pipe 1\"", price = 150.0, qty = 10.0)))
        client.deleteAllItems()

        assertEquals("Shop team_alpha", profileAlpha?.storeName)
        assertTrue(capturedCalls.any { it.method == "GET" && it.url.contains("/rest/v1/items") && it.url.contains("team_id=eq.team_alpha") })
        assertTrue(capturedCalls.any { it.method == "GET" && it.url.contains("/rest/v1/store_profile") && it.url.contains("id=eq.profile_team_alpha") })
        assertTrue(capturedCalls.any { it.method == "DELETE" && it.url.contains("/rest/v1/items") && it.url.contains("team_id=eq.team_alpha") })

        val upsertCall = capturedCalls.first { it.method == "POST" && it.url.contains("/rest/v1/items") }
        val upsertedObj = JSONArray(upsertCall.body).getJSONObject(0)
        assertEquals("team_alpha", upsertedObj.getString("team_id"))

        // Switch team to team_beta and verify isolation
        capturedCalls.clear()
        currentTeamId = "team_beta"
        client.fetchAllItems()
        val profileBeta = client.fetchStoreProfile()

        assertEquals("Shop team_beta", profileBeta?.storeName)
        assertTrue(capturedCalls.any { it.method == "GET" && it.url.contains("team_id=eq.team_beta") })
        assertTrue(capturedCalls.any { it.method == "GET" && it.url.contains("id=eq.profile_team_beta") })
    }

    @Test
    fun `zero-team user creates fresh workspace from TeamGateScreen and wipes old cache`() {
        // Seed local Room data from a previous session to verify wipe upon creating a new team
        runTest {
            AppDatabase.getDatabase(app).itemDao().insertAll(
                listOf(Item(id = "stale-1", o = 1, name = "Stale Item", price = 99.0, qty = 5.0))
            )
            assertEquals(1, AppDatabase.getDatabase(app).itemDao().getAllItemsList().size)
        }

        // Seed signed-in user with 0 teams
        AuthManager.seedTestSessionForTest(app, "owner@shop.com", isAdmin = false, teamId = null)

        val vm = StockViewModel(app)
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                val body = when {
                    url.contains("/rest/v1/rpc/create_team") ->
                        """{"team_id":"team_fresh_01","team_name":"Shree Ambika Hardware","invite_code":"HS-K8M2Q9","role":"admin","is_admin":true}"""
                    url.contains("/rest/v1/rpc/get_my_teams") ->
                        """[{"team_id":"team_fresh_01","team_name":"Shree Ambika Hardware","invite_code":"HS-K8M2Q9","role":"admin","is_admin":true}]"""
                    url.contains("/rest/v1/rpc/get_team_members") ->
                        """[{"user_email":"owner@shop.com","role":"admin","is_admin":true}]"""
                    else -> "[]"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        vm.authManager.supabaseConfigOverrideForTests = "https://mock.supabase.co" to "anon-key"
        vm.authManager.httpClient = mockHttp

        assertNull(vm.activeTeam.value)

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                TeamGateScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("team_gate_card").assertIsDisplayed()
        composeRule.onNodeWithTag("team_gate_signout_button").assertIsDisplayed()
        composeRule.onNodeWithTag("team_name_input").performScrollTo().performTextInput("Shree Ambika Hardware")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("team_create_button").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            vm.activeTeam.value != null
        }

        val active = vm.activeTeam.value
        assertNotNull(active)
        assertEquals("team_fresh_01", active?.id)
        assertEquals("Shree Ambika Hardware", active?.name)
        assertEquals("HS-K8M2Q9", active?.inviteCode)
        assertTrue(active?.isAdmin == true)
        assertTrue(vm.isAdmin.value)
        assertEquals("Shree Ambika Hardware", vm.effectiveStoreTitle.value)

        // Old Room items must have been cleared for a fresh empty workspace
        runTest {
            assertTrue(AppDatabase.getDatabase(app).itemDao().getAllItemsList().isEmpty())
        }
    }

    @Test
    fun `joining team by invite link prefills TeamGateScreen and enrolls user as staff`() {
        AuthManager.seedTestSessionForTest(app, "clerk@shop.com", isAdmin = true, teamId = null)

        val vm = StockViewModel(app)
        var capturedJoinPayload = ""
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                val buf = Buffer()
                req.body?.writeTo(buf)
                val reqBody = buf.readUtf8()
                val body = when {
                    url.contains("/rest/v1/rpc/join_team_by_code") -> {
                        capturedJoinPayload = reqBody
                        """{"team_id":"team_joined_02","team_name":"Patel Bolts & Tools","invite_code":"HS-XYZ789","role":"staff","is_admin":false}"""
                    }
                    url.contains("/rest/v1/rpc/get_my_teams") ->
                        """[{"team_id":"team_joined_02","team_name":"Patel Bolts & Tools","invite_code":"HS-XYZ789","role":"staff","is_admin":false}]"""
                    url.contains("/rest/v1/rpc/get_team_members") ->
                        """[{"user_email":"boss@patel.com","role":"admin","is_admin":true},{"user_email":"clerk@shop.com","role":"staff","is_admin":false}]"""
                    else -> "[]"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        vm.authManager.supabaseConfigOverrideForTests = "https://mock.supabase.co" to "anon-key"
        vm.authManager.httpClient = mockHttp

        assertTrue(vm.handlePendingJoinLink(Uri.parse("hardwarestock://join?code=HS-XYZ789")))
        assertEquals("HS-XYZ789", vm.pendingJoinCode.value)

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                TeamGateScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        // Pending join link automatically switches to Join tab & enables Join button
        composeRule.onNodeWithTag("team_invite_code_input").assertIsDisplayed()
        composeRule.onNodeWithTag("team_join_button").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            vm.activeTeam.value?.id == "team_joined_02"
        }

        val joined = vm.activeTeam.value
        assertNotNull(joined)
        assertEquals("Patel Bolts & Tools", joined?.name)
        assertEquals("staff", joined?.role)
        assertFalse(joined?.isAdmin == true)
        assertFalse(vm.isAdmin.value)
        assertNull(vm.pendingJoinCode.value)
        assertEquals("HS-XYZ789", JSONObject(capturedJoinPayload).getString("p_invite_code"))
    }

    @Test
    fun `missing schema cache rpc maps PGRST202 cleanly and retry sync recovers legacy team`() {
        val rawSchemaCacheErr =
            """{"code":"PGRST202","details":"Searched for the function public.join_team_by_code with parameter p_invite_code","hint":null,"message":"Could not find the function public.join_team_by_code(p_invite_code) in the schema cache"}"""
        val friendly = AuthManager.friendlySupabaseError(rawSchemaCacheErr, 404)
        assertTrue(friendly.contains("supabase_security_rls.sql"))

        AuthManager.seedTestSessionForTest(app, "legacy@shop.com", isAdmin = false, teamId = null)
        val vm = StockViewModel(app)
        var returnTeams = false

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("/auth/v1/user") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"email":"legacy@shop.com","app_metadata":{}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    url.contains("/rest/v1/rpc/get_my_teams") && !returnTeams -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body(rawSchemaCacheErr.toResponseBody("application/json".toMediaType()))
                        .build()
                    url.contains("/rest/v1/rpc/get_my_teams") && returnTeams -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""[{"team_id":"default-store-team","team_name":"Hardware Depot","invite_code":"HS-LEGACY","role":"admin","is_admin":true}]""".toResponseBody("application/json".toMediaType()))
                        .build()
                    url.contains("/rest/v1/rpc/get_team_members") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""[{"user_email":"legacy@shop.com","role":"admin","is_admin":true}]""".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("[]".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        vm.authManager.supabaseConfigOverrideForTests = "https://mock.supabase.co" to "anon-key"
        vm.authManager.httpClient = mockHttp

        composeRule.setContent {
            StockManagerTheme(darkTheme = false) {
                TeamGateScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        // Verify Use Legacy Store Code button is present on Join tab
        composeRule.onNodeWithTag("team_tab_join").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("team_use_legacy_code_button").performScrollTo().assertIsDisplayed()

        // Simulate initial failed team sync -> error banner appears
        vm.retrySyncTeams()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            !vm.teamSyncError.value.isNullOrBlank()
        }
        composeRule.onNodeWithTag("team_sync_error_banner").performScrollTo().assertIsDisplayed()

        // After SQL migration runs, tapping Retry Sync Existing Team recovers default-store-team
        returnTeams = true
        composeRule.onNodeWithTag("team_retry_sync_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            vm.activeTeam.value?.id == "default-store-team"
        }
        assertEquals("Hardware Depot", vm.activeTeam.value?.name)
        assertTrue(vm.isAdmin.value)
        assertNull(vm.teamSyncError.value)
    }
}
