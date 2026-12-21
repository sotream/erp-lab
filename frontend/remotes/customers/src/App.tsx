import { Route, Routes } from 'react-router';
import ApplicationDetail from './ApplicationDetail';
import Applications from './Applications';
import Apply from './Apply';
import Detail from './Detail';
import List from './List';
import Register from './Register';
import './customers.css';

export default function App() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path="new" element={<Register />} />
      <Route path="applications" element={<Applications />} />
      <Route path="applications/:id" element={<ApplicationDetail />} />
      <Route path=":id" element={<Detail />} />
      <Route path=":id/apply" element={<Apply />} />
    </Routes>
  );
}
