/* eslint-disable */
/* tslint:disable */
// @ts-nocheck

import axios from 'axios'
import requests, { LocationPrefix } from './requests'

export const request = axios.create({
  baseURL: LocationPrefix,
  withCredentials: true,
});

const fetchers = {
  ...requests(request)
}

export default fetchers;
