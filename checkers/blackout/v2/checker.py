#!/usr/bin/env python3
"""V2 public-API checker: all business domains and five independent flag stores."""

import sys

from runtime import arm_check_deadline, guarded

if __name__ == "__main__" and len(sys.argv) == 3 and sys.argv[1] == "check":
    arm_check_deadline()
    from check_cli import main

    sys.exit(main(sys.argv[2]))

from gornilo import CheckRequest, NewChecker, Verdict, VulnChecker

from flags import FLAGPLACES, put_flag, get_flag

checker = NewChecker()


@checker.define_check
def check_service(request: CheckRequest) -> Verdict:
    def operation():
        from scenarios import run_all

        run_all(request.hostname)
        return Verdict.OK()

    return guarded(operation, check=True)


class FlagChecker(VulnChecker):
    put = staticmethod(put_flag)
    get = staticmethod(get_flag)


for kind, field in FLAGPLACES:
    checker.define_vuln(f"{kind}.{field}: JSON organization_id/type/id/email")(FlagChecker)


if __name__ == "__main__":
    checker.run()
