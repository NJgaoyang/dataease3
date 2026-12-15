#!/usr/bin/env python3
"""Standalone AI regression entry. Offline Maven, current sources, isolated fixtures only.

No running DataEase, external model, business database, release output or production configuration.
The previous upstream commercial-license runner remains in Git history; it is not a
valid acceptance suite for standalone RBAC and is never run implicitly.
"""
import argparse
from pathlib import Path
import subprocess
import sys

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    scope = parser.add_mutually_exclusive_group()
    scope.add_argument('--conversation', action='store_true', help='real local model transport and RBAC conversation integration')
    scope.add_argument('--identity-scope', action='store_true', help='standalone RBAC identity and session-family boundaries')
    scope.add_argument('--report', action='store_true', help='report planning, preview, save, history, grouping and report integration')
    scope.add_argument('--runtime', action='store_true', help='current standalone AI runtime/identity and report regression')
    scope.add_argument('--all-backend', action='store_true', help='all backend Maven tests')
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    tests = None
    if args.conversation:
        tests = 'AiReportConversationIntegrationTest,AiReportFollowUpBoundaryTest'
    elif args.identity_scope:
        tests = 'CommunityAiIdentityTest'
    elif args.report:
        tests = 'AiReport*Test,IndicatorPeriodBoundaryTest,DatasetAuthorizedJoinQueryTest'
    elif not args.all_backend:
        tests = 'AiReport*Test,CommunityAiIdentityTest,IndicatorPeriodBoundaryTest,DatasetAuthorizedJoinQueryTest,AiOutboundBoundaryTest'
    # SDK and backend build share the same lock with package.sh. Use the local
    # configured Maven repository, never unpack a historical fat JAR.
    command = ['bash','scripts/with-build-lock.sh','bash','-euo','pipefail','-c',
               'mvn -o -f sdk/pom.xml install -Dcheckstyle.skip=true -DskipTests && '
               'mvn -o -f core/core-backend/pom.xml test -Dcheckstyle.skip=true'
               + (' -Dtest="$1" -Dsurefire.failIfNoSpecifiedTests=true' if tests else ''),
               'ai-standalone-regression']
    if tests:
        command.append(tests)
    return subprocess.call(command, cwd=str(root))

if __name__ == '__main__':
    sys.exit(main())
