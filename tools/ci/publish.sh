#!/usr/bin/env bash
# Puts a folder of pictures, reports or builds on a branch of its own, so they can be looked at later. The branch is
# written anew each time; nothing else in the repository changes.
# usage: TOKEN=<GitHub's token> publish.sh <folder> <branch> <what it is>
set -eu
cd "$1"
echo "$GITHUB_SHA $GITHUB_RUN_NUMBER" >from.txt
git init -q -b w
git add .
git -c user.name=build -c user.email=build@users.noreply.github.com commit -qm "$3, build $GITHUB_RUN_NUMBER"
# Several machines push at the same time, so a refused one tries again.
for try in 1 2 3 4 5; do
  git push -qf "https://x-access-token:$TOKEN@github.com/$GITHUB_REPOSITORY" "w:refs/heads/$2" && exit 0
  sleep $((try * 7))
done
exit 1
