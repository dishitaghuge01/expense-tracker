# Source from the repository root: source ops/release/android-env.sh
# Works on Linux and in Git Bash on Windows. No credentials or signing keys.
if [ -d "$HOME/.expense-tracker-toolchain" ]; then
  _toolchain="$HOME/.expense-tracker-toolchain"               # Windows setup, 2026-12-25
else
  _toolchain="$HOME/.local/share/expense-tracker-toolchain"   # Arch setup
fi
export JAVA_HOME="$_toolchain/jdk17"
export ANDROID_HOME="$_toolchain/android-sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
export PYTHONUTF8=1
unset _toolchain
