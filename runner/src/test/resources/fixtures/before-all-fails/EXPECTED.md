compilation: OK
suites:
  fixture.before_all_fails.FailingBeforeAllTest: ERROR [none: the class failed as a whole]
  fixture.before_all_fails.SafeTest: COMPLETED [PASSED]
note: Verifies that a suite throwing an exception in @BeforeAll is marked as ERROR without affecting independent suites.
