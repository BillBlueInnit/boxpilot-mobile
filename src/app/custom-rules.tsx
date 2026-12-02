import { Redirect } from 'expo-router';

/** Custom rules live inline in Section ① of the unified Rules page (matching desktop). */
export default function CustomRulesRedirect() {
  return <Redirect href="/rules" />;
}
