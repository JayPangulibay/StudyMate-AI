const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated user: denied across subjects, settings, and studyPlans", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("subjects").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("subjects")
      .doc("subj_1")
      .set({
        userId: ALICE_UID,
        name: "Calculus II",
        examDate: "2026-12-20",
        difficulty: "HARD",
        createdAt: now,
        updatedAt: now,
      })
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("settings")
      .doc("preferences")
      .get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("studyPlans")
      .get()
  );
});

test("Authenticated owner: valid Subject create, partial update, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  const subjectRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("subjects")
    .doc("subj_calc");

  await assertSucceeds(
    subjectRef.set({
      userId: ALICE_UID,
      name: "Calculus II",
      examDate: "2026-12-20",
      difficulty: "HARD",
      notes: "Integrals and series",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    subjectRef.update({
      name: "Calculus II Final",
      difficulty: "MEDIUM",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("subjects").get()
  );

  // Reject immutable createdAt modification
  await assertFails(
    subjectRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field / @DocumentId 'id' inside document body
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("subjects")
      .doc("subj_ghost")
      .set({
        id: "subj_ghost",
        userId: ALICE_UID,
        name: "Physics",
        examDate: "2026-12-22",
        difficulty: "EASY",
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject invalid date format and future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("subjects")
      .doc("subj_bad_date")
      .set({
        userId: ALICE_UID,
        name: "Biology",
        examDate: "12/22/2026",
        difficulty: "EASY",
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("subjects")
      .doc("subj_future")
      .set({
        userId: ALICE_UID,
        name: "Chemistry",
        examDate: "2026-12-22",
        difficulty: "EASY",
        createdAt: new Date(Date.now() + 60000),
        updatedAt: created,
      })
  );

  await assertSucceeds(subjectRef.delete());
});

test("Authenticated owner: StudyPreferences create and update succeed only at doc 'preferences'", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  const prefRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("settings")
    .doc("preferences");

  await assertSucceeds(
    prefRef.set({
      userId: ALICE_UID,
      dailyStudyHours: 4.5,
      preferredSessionMinutes: 50,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    prefRef.update({
      dailyStudyHours: 6.0,
      preferredSessionMinutes: 60,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject invalid study hours (> 16)
  await assertFails(
    prefRef.update({
      dailyStudyHours: 24.0,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject arbitrary setting doc ID
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("settings")
      .doc("other")
      .set({
        userId: ALICE_UID,
        dailyStudyHours: 4.0,
        preferredSessionMinutes: 45,
        createdAt: created,
        updatedAt: created,
      })
  );
});

test("Authenticated owner: StudyPlan create, session toggle update, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  const planRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("studyPlans")
    .doc("plan_1");

  const initialDays = [
    {
      dayLabel: "Day 1 • Dec 12",
      focusTip: "Prioritize high-difficulty derivations first.",
      sessions: [
        {
          subjectName: "Calculus II",
          timeSlot: "09:00 AM - 10:30 AM",
          durationMinutes: 90,
          difficulty: "HARD",
          activity: "Practice integration by parts problems",
          completed: false,
        },
      ],
    },
  ];

  await assertSucceeds(
    planRef.set({
      userId: ALICE_UID,
      title: "Finals Sprint Plan",
      summary: "Focuses on Calculus II before upcoming exams.",
      dailyStudyHours: 4.0,
      totalSessions: 1,
      generatedBy: "GEMINI_AI",
      days: initialDays,
      createdAt: created,
      updatedAt: created,
    })
  );

  const updatedDays = [
    {
      dayLabel: "Day 1 • Dec 12",
      focusTip: "Prioritize high-difficulty derivations first.",
      sessions: [
        {
          subjectName: "Calculus II",
          timeSlot: "09:00 AM - 10:30 AM",
          durationMinutes: 90,
          difficulty: "HARD",
          activity: "Practice integration by parts problems",
          completed: true,
        },
      ],
    },
  ];

  await assertSucceeds(
    planRef.update({
      days: updatedDays,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject mutating generatedBy
  await assertFails(
    planRef.update({
      generatedBy: "DEMO_MODE",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(planRef.delete());
});

test("Cross-user isolation: Bob cannot read or mutate Alice's subjects, settings, or plans", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const adminDb = context.firestore();
    const now = new Date(Date.now() - 5000);
    await adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("subjects")
      .doc("subj_1")
      .set({
        userId: ALICE_UID,
        name: "Linear Algebra",
        examDate: "2026-12-18",
        difficulty: "MEDIUM",
        createdAt: now,
        updatedAt: now,
      });
    await adminDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("studyPlans")
      .doc("plan_1")
      .set({
        userId: ALICE_UID,
        title: "Alice Plan",
        summary: "Summary",
        dailyStudyHours: 3.0,
        totalSessions: 1,
        generatedBy: "GEMINI_AI",
        days: [
          {
            dayLabel: "Day 1",
            focusTip: "Stay focused",
            sessions: [],
          },
        ],
        createdAt: now,
        updatedAt: now,
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("subjects").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("subjects")
      .doc("subj_1")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("subjects")
      .doc("subj_1")
      .update({ name: "Hacked" })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("studyPlans").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("studyPlans")
      .doc("plan_1")
      .delete()
  );
});
