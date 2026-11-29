package com.whoiswei.bushinailong.config;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.whoiswei.bushinailong.config.ScopeRequests.Result.*;

public final class ScopeRequestsTest {
    private static final String TARGET = "example.target";
    private final List<Runnable> timeouts = new ArrayList<>();
    private final ScopeRequests requests = new ScopeRequests(timeouts::add);
    private final Client client = new Client();

    @Test public void existingPermissionDoesNotShowAnotherPrompt() {
        client.scope.add(TARGET);
        List<ScopeRequests.Result> results = new ArrayList<>();
        requests.request(TARGET, client, results::add);
        assertEquals(List.of(ALREADY_GRANTED), results);
        assertTrue(client.completions.isEmpty());
        assertTrue(timeouts.isEmpty());
    }

    @Test public void repeatedClicksShareOnePromptAndBothReceiveApproval() {
        List<ScopeRequests.Result> first = new ArrayList<>(), second = new ArrayList<>();
        requests.request(TARGET, client, first::add);
        requests.request(TARGET, client, second::add);
        assertEquals(1, client.completions.size());
        client.scope.add(TARGET);
        client.completions.get(0).run();
        assertEquals(List.of(PENDING, GRANTED), first);
        assertEquals(first, second);
        timeouts.get(0).run();
        assertEquals(2, first.size());
    }

    @Test public void callbackWithoutTheRequestedPermissionDoesNotCountAsApproval() {
        List<ScopeRequests.Result> results = new ArrayList<>();
        requests.request(TARGET, client, results::add);
        client.scope.add("example.unrelated");
        client.completions.get(0).run();
        assertEquals(List.of(PENDING, NOT_GRANTED), results);
        assertEquals(Set.of("example.unrelated"), client.scope);
    }

    @Test public void timeoutRechecksPermissionWhenTheFrameworkLosesItsCallback() {
        List<ScopeRequests.Result> results = new ArrayList<>();
        requests.request(TARGET, client, results::add);
        client.scope.add(TARGET);
        timeouts.get(0).run();
        assertEquals(List.of(PENDING, GRANTED), results);
    }

    @Test public void lateCallbackCannotResolveANewerRequest() {
        List<ScopeRequests.Result> old = new ArrayList<>(), current = new ArrayList<>();
        requests.request(TARGET, client, old::add);
        timeouts.get(0).run();
        assertEquals(List.of(PENDING, TIMED_OUT), old);
        requests.request(TARGET, client, current::add);
        client.completions.get(0).run();
        assertEquals(List.of(PENDING), current);
        client.scope.add(TARGET);
        client.completions.get(1).run();
        assertEquals(List.of(PENDING, GRANTED), current);
        assertEquals(List.of(PENDING, TIMED_OUT), old);
    }

    @Test public void serviceDeathReleasesPendingRequestsAndIgnoresLateApproval() {
        List<ScopeRequests.Result> results = new ArrayList<>();
        requests.request(TARGET, client, results::add);
        requests.disconnect();
        client.scope.add(TARGET);
        client.completions.get(0).run();
        timeouts.get(0).run();
        assertEquals(List.of(PENDING, UNAVAILABLE), results);
    }

    @Test public void unavailableFrameworkDoesNotStartARequest() {
        List<ScopeRequests.Result> results = new ArrayList<>();
        requests.request(TARGET, null, results::add);
        assertEquals(List.of(UNAVAILABLE), results);
        assertTrue(timeouts.isEmpty());
    }

    @Test public void requestFailureAllowsAnExplicitRetry() {
        List<ScopeRequests.Result> failed = new ArrayList<>(), retry = new ArrayList<>();
        client.failRequest = true;
        requests.request(TARGET, client, failed::add);
        assertEquals(List.of(PENDING, FAILED), failed);
        client.failRequest = false;
        requests.request(TARGET, client, retry::add);
        client.scope.add(TARGET);
        client.completions.get(0).run();
        assertEquals(List.of(PENDING, GRANTED), retry);
    }

    @Test public void revokedPermissionIsNotRememberedAsStillGranted() {
        client.scope.add(TARGET);
        requests.request(TARGET, client, ignored -> {});
        client.scope.clear();
        List<ScopeRequests.Result> results = new ArrayList<>();
        requests.request(TARGET, client, results::add);
        assertEquals(List.of(PENDING), results);
        assertEquals(1, client.completions.size());
    }

    @Test public void failedPermissionReadNeverStartsAPromptOrReportsSuccess() {
        List<ScopeRequests.Result> results = new ArrayList<>();
        client.failRead = true;
        requests.request(TARGET, client, results::add);
        assertEquals(List.of(FAILED), results);
        assertTrue(client.completions.isEmpty());
    }

    private static final class Client implements ScopeRequests.Client {
        final Set<String> scope = new HashSet<>();
        final List<Runnable> completions = new ArrayList<>();
        boolean failRead, failRequest;
        @Override public List<String> getScope() {
            if (failRead) throw new IllegalStateException("Service unavailable");
            return new ArrayList<>(scope);
        }
        @Override public void request(String pkg, Runnable completed) {
            assertEquals(TARGET, pkg);
            if (failRequest) throw new IllegalStateException("Request failed");
            completions.add(completed);
        }
    }
}
