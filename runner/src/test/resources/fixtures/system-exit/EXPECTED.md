compilation: OK
suites:
  fixture.system_exit.ExitTest: ERROR [none: the JVM exited without reporting that it finished]
  fixture.system_exit.SafeTest: COMPLETED [PASSED]
note: Verifies that a test suite causing System.exit does not prevent independent test suites from running and passing.
