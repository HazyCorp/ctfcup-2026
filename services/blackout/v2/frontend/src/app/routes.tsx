import { Restoration } from '../restoration';
import { Overview } from '../portal/overview/Overview';
import { Topology } from '../portal/topology/Topology';
import { Assets } from '../portal/assets/Assets';
import { Incidents } from '../portal/incidents/Incidents';
import { Workorders } from '../portal/workorders/Workorders';
import { Switching } from '../portal/switching/Switching';
import { PlannedOutages } from '../portal/outages/PlannedOutages';
import { Shifts } from '../portal/shifts/Shifts';
import { Members } from '../portal/members/Members';
import { Clients } from '../portal/integrations/Clients';
import { Sources } from '../portal/integrations/Sources';
import { Diagnostics } from '../portal/diagnostics/Diagnostics';
import { Profile } from '../account/Profile';
import { Sessions } from '../account/Sessions';
import type { User } from './types';

type PageContentProps = {
  page: string;
  user: User;
  can: (role: string) => boolean;
  allDistricts: boolean;
  navigate: (page: string) => void;
};

export function PageContent({ page, user, can, allDistricts, navigate }: PageContentProps) {
  const userId = user.id;

  if (page.startsWith('restoration')) {
    return <Restoration route={page} can={can} userId={userId} />;
  }

  switch (page) {
    case 'overview':
      return <Overview navigate={navigate} />;
    case 'topology':
      return <Topology can={can} />;
    case 'assets':
      return <Assets can={can} />;
    case 'incidents':
      return <Incidents can={can} />;
    case 'workorders':
    case 'crew':
      return <Workorders can={can} userId={userId} crew={page === 'crew'} />;
    case 'switching':
      return <Switching can={can} userId={userId} />;
    case 'planned-outages':
      return <PlannedOutages can={can} />;
    case 'shifts':
      return <Shifts can={can} userId={userId} />;
    case 'members':
      return <Members can={can} userId={userId} allDistricts={allDistricts} />;
    case 'clients':
      return (
        <>
          <Clients can={can} />
          <Sources />
        </>
      );
    case 'diagnostics':
      return <Diagnostics />;
    default:
      return (
        <>
          <Profile user={user} />
          {!user.must_change_password && <Sessions />}
        </>
      );
  }
}
