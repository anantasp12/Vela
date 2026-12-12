const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_vela_123";
const BOB_UID = "bob_vela_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any user profile or subcollections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = pastDate();

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("tasks").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("schedules").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("daily_reports").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("tasks").doc("t1").set({
      userId: ALICE_UID,
      title: "Unauthorized task",
      category: "STUDY",
      completed: false,
      archived: false,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("UserProfile: owner create, partial update, cross-user denial, ghost field & zero-deletion enforcement", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      themeMode: "DARK",
      voiceGender: "FEMALE",
      strictModeEnabled: false,
      blockedPackages: ["com.instagram.android"],
      activeSessionEndEpochMs: 0,
      activeSessionMode: "NONE",
      activeSessionStrict: false,
      activeSessionDurationMinutes: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update matching VelaRepository.updateUserPreferences
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      voiceGender: "MALE",
      strictModeEnabled: true,
      updatedAt: pastDate(1000),
    })
  );

  // Shadow/Ghost field injection must fail
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: pastDate(500),
    })
  );

  // Cross-user read & write must fail
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hacked",
      updatedAt: pastDate(500),
    })
  );

  // Zero-Deletion Protection: delete must fail even for owner
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).delete());
});

test("Schedules, Tasks, Memories, ChatMessages: valid create, update, archive, list, and zero-deletion", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(10000);

  // Schedule
  const schedRef = aliceDb.collection("users").doc(ALICE_UID).collection("schedules").doc("sched_1");
  await assertSucceeds(
    schedRef.set({
      userId: ALICE_UID,
      label: "Morning Study",
      mode: "STUDY",
      startMinuteOfDay: 360,
      endMinuteOfDay: 480,
      daysOfWeek: [1, 2, 3, 4, 5],
      enabled: true,
      strictLocked: true,
      archived: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    schedRef.update({
      archived: true,
      enabled: false,
      updatedAt: pastDate(1000),
    })
  );
  await assertFails(schedRef.delete());

  // Task
  const taskRef = aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("task_1");
  await assertSucceeds(
    taskRef.set({
      userId: ALICE_UID,
      title: "Revise Physics Chapter 4",
      category: "STUDY",
      completed: false,
      archived: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(taskRef.update({ completed: true, updatedAt: pastDate(1000) }));
  await assertSucceeds(taskRef.update({ archived: true, updatedAt: pastDate(500) }));
  await assertFails(taskRef.delete());

  // Memory Note
  const memRef = aliceDb.collection("users").doc(ALICE_UID).collection("memories").doc("mem_1");
  await assertSucceeds(
    memRef.set({
      userId: ALICE_UID,
      content: "I prefer studying math at 6 AM before college.",
      tag: "ROUTINE",
      archived: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(memRef.update({ archived: true, updatedAt: pastDate(1000) }));
  await assertFails(memRef.delete());

  // Chat Message
  const msgRef = aliceDb.collection("users").doc(ALICE_UID).collection("chat_messages").doc("msg_1");
  await assertSucceeds(
    msgRef.set({
      userId: ALICE_UID,
      role: "ASSISTANT",
      text: "Great job starting your study session.",
      actionSummary: "Started 45m Study Time",
      archived: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertFails(msgRef.delete());

  // Owner list queries succeed; cross-user list queries fail
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("schedules").get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("tasks").get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("chat_messages").get());

  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("tasks").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("memories").get());
});

test("Sessions terminal state locking & DailyReports zero-initialized counters", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = pastDate(15000);

  // Session create -> complete -> terminal lock prevents re-mutating status/completedMinutes
  const sessRef = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_1");
  await assertSucceeds(
    sessRef.set({
      userId: ALICE_UID,
      mode: "STUDY",
      plannedMinutes: 45,
      completedMinutes: 0,
      strictEnforced: true,
      status: "ACTIVE",
      dateKey: "2026-12-11",
      archived: false,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    sessRef.update({
      completedMinutes: 45,
      status: "COMPLETED",
      updatedAt: pastDate(2000),
    })
  );
  // Trying to tamper with completed session status must fail
  await assertFails(
    sessRef.update({
      completedMinutes: 99,
      status: "ACTIVE",
      updatedAt: pastDate(1000),
    })
  );
  // Archiving completed session still works
  await assertSucceeds(
    sessRef.update({
      archived: true,
      updatedAt: pastDate(500),
    })
  );
  await assertFails(sessRef.delete());

  // DailyReport create & increment
  const repRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("daily_reports")
    .doc("2026-12-11");
  await assertSucceeds(
    repRef.set({
      userId: ALICE_UID,
      dateKey: "2026-12-11",
      focusMinutes: 45,
      studyMinutes: 45,
      workMinutes: 0,
      completedSessions: 1,
      blockedAttempts: 2,
      emergencyOpens: 1,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    repRef.update({
      blockedAttempts: 3,
      updatedAt: pastDate(1000),
    })
  );
  // Invalid future timestamp must fail
  await assertFails(
    repRef.update({
      blockedAttempts: 4,
      updatedAt: new Date(Date.now() + 60000),
    })
  );
  await assertFails(repRef.delete());
});

test("Subscriptions: new user trial creation, anti-tampering, renewal request, and zero-deletion", async () => {
  const aliceDb = testEnv
    .authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true })
    .firestore();
  const bobDb = testEnv
    .authenticatedContext(BOB_UID, { email: "bob@example.com", email_verified: true })
    .firestore();
  const created = pastDate(10000);

  // Regular user CANNOT self-create as ACTIVE or LIFETIME
  await assertFails(
    aliceDb.collection("subscriptions").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      status: "LIFETIME",
      planLabel: "Lifetime",
      expiresAtEpochMs: 0,
      renewalRequested: false,
      requestNote: "",
      revokedReason: "",
      aiEnabled: true,
      neuralVoiceEnabled: false,
      dailyAiLimitOverride: -1,
      trialStartedAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Regular user CANNOT self-grant Neural Voice or custom AI limit on create
  await assertFails(
    aliceDb.collection("subscriptions").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      status: "TRIAL",
      planLabel: "Free Trial",
      expiresAtEpochMs: 0,
      renewalRequested: false,
      requestNote: "",
      revokedReason: "",
      aiEnabled: true,
      neuralVoiceEnabled: true,
      dailyAiLimitOverride: 500,
      trialStartedAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Regular user CANNOT spoof another user's email
  await assertFails(
    aliceDb.collection("subscriptions").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "anantshreeprajapat982@gmail.com",
      displayName: "Fake Owner",
      status: "TRIAL",
      planLabel: "Free Trial",
      expiresAtEpochMs: 0,
      renewalRequested: false,
      requestNote: "",
      revokedReason: "",
      aiEnabled: true,
      neuralVoiceEnabled: false,
      dailyAiLimitOverride: -1,
      trialStartedAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Regular user CAN create their own TRIAL subscription once with safe defaults
  const aliceSubRef = aliceDb.collection("subscriptions").doc(ALICE_UID);
  await assertSucceeds(
    aliceSubRef.set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      status: "TRIAL",
      planLabel: "Free Trial",
      expiresAtEpochMs: 0,
      renewalRequested: false,
      requestNote: "",
      revokedReason: "",
      aiEnabled: true,
      neuralVoiceEnabled: false,
      dailyAiLimitOverride: -1,
      trialStartedAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Regular user CAN read own subscription and submit a renewal request
  await assertSucceeds(aliceSubRef.get());
  await assertSucceeds(
    aliceSubRef.update({
      renewalRequested: true,
      requestNote: "Please approve my monthly study pass",
      updatedAt: pastDate(1000),
    })
  );

  // Regular user CANNOT tamper with status, expiresAtEpochMs, aiEnabled, neuralVoiceEnabled, or trialStartedAt
  await assertFails(
    aliceSubRef.update({
      status: "ACTIVE",
      expiresAtEpochMs: Date.now() + 30 * 86400000,
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    aliceSubRef.update({
      neuralVoiceEnabled: true,
      dailyAiLimitOverride: 500,
      updatedAt: pastDate(300),
    })
  );
  await assertFails(
    aliceSubRef.update({
      trialStartedAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );

  // Regular user CANNOT delete subscription to restart free trial
  await assertFails(aliceSubRef.delete());

  // Cross-user read and listing /subscriptions must fail for non-owners
  await assertFails(bobDb.collection("subscriptions").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("subscriptions").get());
  await assertFails(bobDb.collection("subscriptions").get());
});

test("Owner Admin Panel: verified owner manages users, global trial settings, and revocation blocks writes", async () => {
  const OWNER_UID = "owner_anant_uid";
  const OWNER_EMAIL = "anantshreeprajapat982@gmail.com";

  const ownerDb = testEnv
    .authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: true })
    .firestore();
  const unverifiedOwnerDb = testEnv
    .authenticatedContext(OWNER_UID, { email: OWNER_EMAIL, email_verified: false })
    .firestore();
  const aliceDb = testEnv
    .authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true })
    .firestore();
  const created = pastDate(15000);

  // Non-owner and unverified owner CANNOT write app_settings/access_control
  const configPayload = {
    allowNewTrials: true,
    defaultTrialDays: 3,
    ownerContactNote: "Message the owner to activate your Vela Focus subscription.",
    latestVersionCode: 2,
    latestVersionName: "1.1",
    updateDownloadUrl: "https://example.com/vela-focus-update",
    updateNotes: "Cleaner blocking shield and better voice assistant.",
    forceUpdate: false,
    defaultDailyAiLimit: 10,
    allowAiInTrial: false,
    allowNeuralVoiceForUsers: false,
    useLiteModelForUsers: true,
    updatedAt: created,
  };
  await assertFails(aliceDb.collection("app_settings").doc("access_control").set(configPayload));
  await assertFails(unverifiedOwnerDb.collection("app_settings").doc("access_control").set(configPayload));

  // Non-HTTPS update URL must fail even for Owner
  await assertFails(
    ownerDb.collection("app_settings").doc("access_control").set({
      ...configPayload,
      updateDownloadUrl: "javascript:alert(1)",
    })
  );

  // Verified Owner CAN write app_settings/access_control, and signed-in users CAN get it (not list)
  await assertSucceeds(ownerDb.collection("app_settings").doc("access_control").set(configPayload));
  await assertSucceeds(aliceDb.collection("app_settings").doc("access_control").get());
  await assertFails(aliceDb.collection("app_settings").get());
  await assertFails(ownerDb.collection("app_settings").doc("access_control").delete());

  // Alice starts trial and creates a task
  await assertSucceeds(
    aliceDb.collection("subscriptions").doc(ALICE_UID).set({
      userId: ALICE_UID,
      email: "alice@example.com",
      displayName: "Alice",
      status: "TRIAL",
      planLabel: "Free Trial",
      expiresAtEpochMs: 0,
      renewalRequested: false,
      requestNote: "",
      revokedReason: "",
      aiEnabled: true,
      neuralVoiceEnabled: false,
      dailyAiLimitOverride: -1,
      trialStartedAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("t_before").set({
      userId: ALICE_UID,
      title: "Active trial task",
      category: "STUDY",
      completed: false,
      archived: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Verified Owner CAN list all subscriptions, approve Alice for 30 days, toggle AI/voice controls, then revoke Alice
  await assertSucceeds(ownerDb.collection("subscriptions").get());
  await assertSucceeds(
    ownerDb.collection("subscriptions").doc(ALICE_UID).update({
      status: "ACTIVE",
      planLabel: "30-Day Pass",
      expiresAtEpochMs: Date.now() + 30 * 86400000,
      renewalRequested: false,
      requestNote: "",
      revokedReason: "",
      aiEnabled: false,
      neuralVoiceEnabled: true,
      dailyAiLimitOverride: 25,
      updatedAt: pastDate(2000),
    })
  );

  // Owner revokes Alice immediately
  await assertSucceeds(
    ownerDb.collection("subscriptions").doc(ALICE_UID).update({
      status: "REVOKED",
      planLabel: "Revoked",
      revokedReason: "Subscription cancelled by owner",
      updatedAt: pastDate(1000),
    })
  );

  // Database-level enforcement: revoked Alice can NO LONGER write new tasks or profiles
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tasks").doc("t_after_revoke").set({
      userId: ALICE_UID,
      title: "Should be denied",
      category: "STUDY",
      completed: false,
      archived: false,
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      themeMode: "DARK",
      voiceGender: "FEMALE",
      strictModeEnabled: false,
      blockedPackages: [],
      activeSessionEndEpochMs: 0,
      activeSessionMode: "NONE",
      activeSessionStrict: false,
      activeSessionDurationMinutes: 0,
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );
});

test("DeviceTrials: one-trial-per-device claim is immutable and blocks overwrites or deletes", async () => {
  const aliceDb = testEnv
    .authenticatedContext(ALICE_UID, { email: "alice@example.com", email_verified: true })
    .firestore();
  const bobDb = testEnv
    .authenticatedContext(BOB_UID, { email: "bob@example.com", email_verified: true })
    .firestore();
  const deviceHash = "a".repeat(64);
  const created = pastDate(5000);

  // First account on phone claims trial once
  await assertSucceeds(
    aliceDb.collection("device_trials").doc(deviceHash).set({
      deviceHash,
      firstUserId: ALICE_UID,
      firstEmail: "alice@example.com",
      trialStartedAt: created,
    })
  );

  // Second account on same phone can check the device lock, but CANNOT overwrite or delete it
  await assertSucceeds(bobDb.collection("device_trials").doc(deviceHash).get());
  await assertFails(
    bobDb.collection("device_trials").doc(deviceHash).set({
      deviceHash,
      firstUserId: BOB_UID,
      firstEmail: "bob@example.com",
      trialStartedAt: pastDate(1000),
    })
  );
  await assertFails(aliceDb.collection("device_trials").doc(deviceHash).delete());
  await assertFails(bobDb.collection("device_trials").get());
});

test("DailyAiUsage: monotonic +1 increments only, no reset, no delete, no cross-user tampering", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(5000);
  const usageRef = aliceDb.collection("users").doc(ALICE_UID).collection("ai_usage").doc("2026-12-12");

  // Cannot initialize at 0 or jump straight to 5
  await assertFails(
    usageRef.set({
      userId: ALICE_UID,
      dateKey: "2026-12-12",
      messageCount: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Valid initial count = 1
  await assertSucceeds(
    usageRef.set({
      userId: ALICE_UID,
      dateKey: "2026-12-12",
      messageCount: 1,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Valid +1 increment to 2
  await assertSucceeds(
    usageRef.update({
      messageCount: 2,
      updatedAt: pastDate(2000),
    })
  );

  // Cannot decrement/reset back to 1 or 0
  await assertFails(
    usageRef.update({
      messageCount: 1,
      updatedAt: pastDate(1000),
    })
  );

  // Cannot delete to reset daily quota, and Bob cannot read Alice's usage
  await assertFails(usageRef.delete());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ai_usage").doc("2026-12-12").get());
});


